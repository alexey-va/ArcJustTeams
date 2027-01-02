import assert from 'node:assert/strict';
import { test, expect } from '@drownek/plugwright';
import nbt from 'prismarine-nbt';

function buttons(value) {
  if (!value || typeof value !== 'object') return [];
  if (value.action?.id && value.label) return [value];
  return Object.values(value).flatMap(buttons);
}

const button = (screen, id) => buttons(screen).find(b => b.action.id.endsWith(`/${id}`));

// Register before sending the command or click. Async menus may send a loading screen first.
async function dialog(player, action, wanted) {
  const screens = [];
  const receive = ({ dialog }) => { if (dialog.data) screens.push(nbt.simplify(dialog.data)); };
  const client = player.bot._client;
  client.on('show_dialog', receive);
  try {
    action();
    const deadline = Date.now() + 12000;
    do {
      const screen = screens.find(s => button(s, wanted));
      if (screen) return screen;
      await player.bot.waitForTicks(1);
    } while (Date.now() < deadline);
    assert.fail(`${player.username} expected ${wanted}, got ${screens.map(s => buttons(s).map(b => b.action.id.split('/').at(-1)))}`);
  } finally { client.off('show_dialog', receive); }
}

function click(player, screen, action, values) {
  const id = button(screen, action)?.action.id;
  assert.ok(id, `Missing ${action} button`);
  const client = player.bot._client;
  if (!values) return client.write('custom_click_action', { id, nbt: { type: 'end' } });
  assert.deepEqual(screen.inputs.map(input => input.key), Object.keys(values));
  // Paper 26.3 prefixes custom dialog input with its byte count. These two short fields fit one VarInt byte.
  const header = client.serializer.createPacketBuffer({ name: 'custom_click_action', params: { id } });
  assert.equal(header.at(-1), 0);
  const data = nbt.proto.createPacketBuffer('anonymousNbt', nbt.comp(
    Object.fromEntries(Object.entries(values).map(([field, value]) => [field, nbt.string(value)]))));
  assert.ok(data.length > 0 && data.length < 128);
  client.writeRaw(Buffer.concat([header.subarray(0, -1), Buffer.from([data.length]), data]));
}

const open = (player, wanted) => dialog(player, () => player.chat('/clans'), wanted);
const follow = (player, screen, action, wanted, fields) =>
  dialog(player, () => click(player, screen, action, fields), wanted);

async function checkNameplate(viewer, target, tagged, expectedFrame = tagged ? '\uE2F2' : null) {
  const deadline = Date.now() + 8000;
  let plates;
  do {
    plates = Object.values(viewer.bot.entities)
      .filter(entity => entity.name === 'text_display')
      .map(entity => JSON.stringify(entity.metadata));
    const theirs = plates.filter(text => text.includes(target.username));
    if (theirs.length === 1 && theirs[0].includes('RIV') === tagged &&
        (expectedFrame ? theirs[0].includes(expectedFrame) : !/[\uE2F2\uE5D0-\uE5E1]/u.test(theirs[0]))) {
      assert.ok(!theirs[0].includes('[RIV]'), 'Nameplate still contains a bracketed tag');
      assert.ok(!plates.some(text => text.includes(viewer.username)), 'A private identity appeared over its own viewer');
      return;
    }
    await viewer.bot.waitForTicks(1);
  } while (Date.now() < deadline);
  assert.fail(`${viewer.username} expected one ${tagged ? 'clan' : 'untagged'} nameplate for ${target.username}, saw ${plates.length} displays`);
}

test('A private clan keeps membership and permissions without repeating an invite after request approval and rejoin', async ({ player: owner, createPlayer }) => {
  const member = await createPlayer({ username: 'RiverGuest' });
  const clan = { name: 'RiverWatch', tag: 'RIV' };
  try {
    const start = await open(owner, 'create');
    const form = await follow(owner, start, 'create', 'create_submit');
    const invalid = await follow(owner, form, 'create_submit', 'create_submit', { ...clan, tag: '!' });
    assert.match(JSON.stringify(invalid.body), /Тег занят/);
    assert.equal(invalid.inputs.find(input => input.key === 'name').initial, clan.name);
    const hub = await follow(owner, invalid, 'create_submit', 'members', clan);
    assert.match(JSON.stringify(hub.title), /RiverWatch/);
    assert.match(JSON.stringify(hub.title), /RIV/);

    const owners = await follow(owner, hub, 'members', 'requests');
    assert.ok(button(owners, 'invite') && button(owners, 'disband') && !button(owners, 'leave'));
    const formInvite = await follow(owner, owners, 'invite', 'invite_submit');
    const invitation = /You have been invited to join RiverWatch\./;
    const beforeInvite = member.getMessageBufferIndex();
    const invited = await follow(owner, formInvite, 'invite_submit', 'requests', { player: member.username });
    await expect(member).toHaveReceivedMessage(invitation, { since: beforeInvite });
    // Login cleanup must keep a real invitation while the guest is still unaffiliated.
    await member.rejoin({ timeout: 20000, clearMessages: true });
    await expect(member).toHaveReceivedMessage(invitation, { since: 0 });

    const visitor = await open(member, 'browse');
    const catalog = await follow(member, visitor, 'browse', 'join_0');
    assert.match(JSON.stringify(button(catalog, 'join_0').label), /RiverWatch/);
    const pending = await follow(member, catalog, 'join_0', 'create');
    assert.match(JSON.stringify(pending.body), /Запрос отправлен/);
    assert.ok(!button(pending, 'members'), 'A pending applicant received the clan hub');
    await checkNameplate(owner, member, false);
    await checkNameplate(member, owner, true);

    const inbox = await follow(owner, invited, 'requests', 'request_0');
    assert.match(JSON.stringify(button(inbox, 'request_0').label), /RiverGuest/);
    const request = await follow(owner, inbox, 'request_0', 'accept');
    assert.ok(button(request, 'deny'));
    const since = member.getMessageBufferIndex();
    click(owner, request, 'accept');
    await expect(member).toHaveReceivedMessage(/You have joined the team RiverWatch\./, { since });
    assert.doesNotMatch(member.messageBuffer.join('\n'), /denied the invitation/);

    const uuid = member.bot.player.uuid;
    await member.rejoin({ timeout: 20000, clearMessages: true });
    assert.equal(member.bot.player.uuid, uuid);
    // justTeams checks pending invites 40 ticks after login.
    await member.bot.waitForTicks(60);
    const loginMessages = member.messageBuffer.join('\n');
    assert.doesNotMatch(loginMessages, invitation);
    assert.doesNotMatch(loginMessages, /pending team invitations?\b/);
    assert.doesNotMatch(loginMessages, /denied the invitation/);
    assert.doesNotMatch(owner.messageBuffer.join('\n'), /denied the team invitation/);
    const joined = await open(member, 'members');
    assert.match(JSON.stringify(joined.title), /RiverWatch/);
    const roster = await follow(member, joined, 'members', 'leave');
    const names = [0, 1].map(i => JSON.stringify(button(roster, `member_${i}`)?.label));
    for (const name of [owner.username, member.username]) {
      assert.ok(names.some(label => label?.includes(name)), `Missing roster entry for ${name}`);
    }
    for (const action of ['invite', 'requests', 'disband']) {
      assert.ok(!button(roster, action), `Ordinary member gained ${action} after rejoin`);
    }
    await checkNameplate(owner, member, true);
    await checkNameplate(member, owner, true);

    const settings = await follow(owner, await open(owner, 'members'), 'settings', 'background');
    const styles = await follow(owner, settings, 'background', 'bg_graphite');
    assert.equal(buttons(styles).filter(b => b.action.id.split('/').pop().startsWith('bg_')).length, 8);
    assert.match(JSON.stringify(button(styles, 'bg_graphite').label), /✔/);
    const saved = await follow(owner, styles, 'bg_crown', 'bg_crown');
    assert.match(JSON.stringify(button(saved, 'bg_crown').label), /✔/);
    assert.match(JSON.stringify(saved.body), /Фон сохранён/);
    await checkNameplate(owner, member, true, '\uE5D0');
    await checkNameplate(member, owner, true, '\uE5D0');
    const reopened = await follow(owner, await open(owner, 'members'), 'settings', 'background');
    const fresh = await follow(owner, reopened, 'background', 'bg_crown');
    assert.match(JSON.stringify(button(fresh, 'bg_crown').label), /✔/);
    const removed = await follow(owner, fresh, 'bg_none', 'bg_none');
    assert.match(JSON.stringify(button(removed, 'bg_none').label), /✔/);
    assert.doesNotMatch(JSON.stringify(button(removed, 'bg_crown').label), /✔/);
    await checkNameplate(owner, member, true, null);
    const readOnly = await follow(member, await open(member, 'members'), 'settings', 'back');
    assert.ok(!button(readOnly, 'background'), 'Member could change clan TAB backgrounds');
  } finally { member.bot.quit(); }
});
