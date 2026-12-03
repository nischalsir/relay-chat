begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;

select no_plan();

-- Everyone here is friends with everyone (friends have their own test).
create function pg_temp.befriend_everyone() returns trigger language plpgsql as $$
begin
  insert into private.friends (a, b) select least(new.id, u.id), greatest(new.id, u.id) from auth.users u
    where u.id <> new.id and u.id::text like '00000000-0000-0000-0000-00000000001%' on conflict do nothing;
  return null;
end $$;
create trigger befriend_everyone after insert on auth.users for each row execute function pg_temp.befriend_everyone();

insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-00000000001a', 'ga@example.com', now()),
  ('00000000-0000-0000-0000-00000000001b', 'gb@example.com', now()),
  ('00000000-0000-0000-0000-00000000001c', 'gc@example.com', now()),
  ('00000000-0000-0000-0000-00000000001d', 'gd@example.com', now()),
  ('00000000-0000-0000-0000-00000000001e', 'ge@example.com', now());
update profiles set username = 'grp_' || right(id::text, 1), display_name = 'Person ' || upper(right(id::text, 1))
  where id::text ~ '^00000000-0000-0000-0000-00000000001[a-e]$';
-- e is not a friend of anyone.
delete from private.friends where a = '00000000-0000-0000-0000-00000000001e' or b = '00000000-0000-0000-0000-00000000001e';

create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-00000000001' || who)::uuid $$;
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object('sub', pg_temp.u(who), 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.g() returns uuid language sql immutable as $$ select '70000000-0000-0000-0000-000000000001'::uuid $$;
create function pg_temp.m(n int) returns uuid language sql immutable as $$ select ('71000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
-- A phone with keys, at a level.
create function pg_temp.phone(who text, device int, lvl int) returns void language sql as $$
  insert into private.e2e_devices (user_id, device_id, registration_id, identity_key, signed_prekey_id, signed_prekey,
    signed_prekey_signature, kyber_prekey_id, kyber_prekey, kyber_prekey_signature, level)
  values (pg_temp.u(who), device, 1, repeat('k', 44), 1, repeat('s', 44), repeat('g', 88), 1, repeat('q', 1100), repeat('g', 88), lvl)
$$;
-- One envelope for every phone of the current members but the sender's.
create function pg_temp.envelopes(sender text, device int) returns jsonb language sql stable security definer as $$
  select coalesce(jsonb_agg(jsonb_build_object('user', d.user_id, 'device', d.device_id, 'kind', 2, 'body', 'x')), '[]')
  from private.e2e_devices d join private.conversation_members m on m.user_id = d.user_id
  where m.conversation_id = pg_temp.g() and m.left_seq is null and not (d.user_id = pg_temp.u(sender) and d.device_id = device)
$$;
-- What the server keeps, looked at from outside.
create function pg_temp.envelope_count(message uuid, who uuid) returns int language sql stable security definer as $$
  select count(*)::int from private.message_envelopes e where e.message_id = message and (who is null or e.user_id = who)
$$;
create function pg_temp.push_group(message uuid) returns text language sql stable security definer as $$
  select max(p.payload ->> 'groupName') from private.push_outbox p where p.payload ->> 'messageId' = message::text
$$;
grant execute on function pg_temp.u(text), pg_temp.act_as(text), pg_temp.g(), pg_temp.m(int), pg_temp.envelopes(text, int),
  pg_temp.envelope_count(uuid, uuid), pg_temp.push_group(uuid) to public;

select pg_temp.phone('a', 1, 4);
select pg_temp.phone('b', 1, 4);
select pg_temp.phone('b', 2, 4);
select pg_temp.phone('c', 1, 3);
select pg_temp.phone('d', 1, 4);

-- b gets pushes.
select pg_temp.act_as('b');
select register_device('device-group-b1', 'Phone', '1.0', true);
reset role;

-- Making one ---------------------------------------------------------------------------------------------
select pg_temp.act_as('a');
select throws_ok($$ select create_group(pg_temp.g(), 'Trip', array[pg_temp.u('b'), pg_temp.u('c')]) $$, 'P0001', 'needs_update',
  'someone whose phone has an older app can''t be put in a group');
select throws_ok($$ select create_group(pg_temp.g(), 'Trip', array[pg_temp.u('e')]) $$, 'P0001', 'not_friends', 'only friends');
select throws_ok($$ select create_group(pg_temp.g(), '  ', array[pg_temp.u('b')]) $$, 'P0001', 'invalid_name', 'a name is needed');
select throws_ok($$ select create_group(pg_temp.g(), 'Trip', array[pg_temp.u('a')]) $$, 'P0001', 'invalid_members', 'someone besides oneself');
select is(create_group(pg_temp.g(), ' Trip ', array[pg_temp.u('b'), pg_temp.u('b')]), pg_temp.g(), 'a group is made');
select is(create_group(pg_temp.g(), 'Trip', array[pg_temp.u('b')]), pg_temp.g(), 'a retry gives the same group');
select is((select title from get_inbox() where conversation_id = pg_temp.g()), 'Trip', 'with its name');
select is((select type from get_inbox() where conversation_id = pg_temp.g()), 'group', 'as a group');
select is((select is_admin from get_inbox() where conversation_id = pg_temp.g()), true, 'whoever made it is admin');
select is((select cardinality(member_ids) from get_inbox() where conversation_id = pg_temp.g()), 2, 'two members');
select is((select text from sync_messages(pg_temp.g(), 0)), 'group:{"k": "created", "name": "Trip"}', 'the chat says it was made');
select is((select count(*)::int from get_group_members(pg_temp.g())), 2, 'members are listed');

-- Messages: only encrypted, for every phone -------------------------------------------------------------
select throws_ok($$ select send_text(pg_temp.m(1), pg_temp.g(), 'readable', null, null) $$, 'P0001', 'encrypted_only',
  'nothing readable goes into a group');
select throws_ok($$ select send_encrypted(pg_temp.m(1), pg_temp.g(), 1, '[{"user": "00000000-0000-0000-0000-00000000001b", "device": 1, "kind": 2, "body": "x"}]'::jsonb, null, false, null) $$,
  'P0001', 'devices_changed', 'every phone of every member gets one');
select is((select type from send_encrypted(pg_temp.m(1), pg_temp.g(), 1, pg_temp.envelopes('a', 1), null, false, null)), 'encrypted', 'an encrypted message goes');
select is(pg_temp.envelope_count(pg_temp.m(1), null), 2, 'to both of b''s phones');
select is(pg_temp.push_group(pg_temp.m(1)), 'Trip', 'the push names the group');

-- Admins ------------------------------------------------------------------------------------------------
reset role;
select pg_temp.act_as('b');
select throws_ok($$ select add_group_members(pg_temp.g(), array[pg_temp.u('d')]) $$, 'P0001', 'not_admin', 'only admins add');
select throws_ok($$ select rename_group(pg_temp.g(), 'Mine') $$, 'P0001', 'not_admin', 'and rename');
select is((select type from send_encrypted(pg_temp.m(2), pg_temp.g(), 1, pg_temp.envelopes('b', 1), null, false, null)), 'encrypted', 'members write');
reset role;
select pg_temp.act_as('a');
select lives_ok($$ select add_group_members(pg_temp.g(), array[pg_temp.u('d')]) $$, 'an admin adds a friend');
select is((select text from sync_messages(pg_temp.g(), 0) order by seq desc limit 1),
  'group:{"k": "added", "name": "Person D", "user": "00000000-0000-0000-0000-00000000001d"}', 'the chat says so');
select lives_ok($$ select rename_group(pg_temp.g(), 'Big trip') $$, 'and renames');
select is((select title from get_inbox() where conversation_id = pg_temp.g()), 'Big trip', 'renamed');
select lives_ok($$ select set_group_admin(pg_temp.g(), pg_temp.u('b'), true) $$, 'and makes b an admin');
select is((select admin from get_group_members(pg_temp.g()) where user_id = pg_temp.u('b')), true, 'b is admin');

-- Message info for each member ----------------------------------------------------------------------------
reset role;
select pg_temp.act_as('b');
select mark_read(pg_temp.g(), 3);
reset role;
select pg_temp.act_as('a');
select isnt((select read_at from group_message_info(pg_temp.m(1)) where user_id = pg_temp.u('b')), null, 'b read it');
select is((select read_at from group_message_info(pg_temp.m(1)) where user_id = pg_temp.u('d')), null, 'd did not');

-- Leaving and removing ---------------------------------------------------------------------------------------
select lives_ok($$ select remove_group_member(pg_temp.g(), pg_temp.u('d')) $$, 'an admin removes d');
reset role;
select pg_temp.act_as('d');
select is((select has_left from get_inbox() where conversation_id = pg_temp.g()), true, 'd still sees the group, as left');
select throws_ok($$ select send_encrypted(pg_temp.m(3), pg_temp.g(), 1, pg_temp.envelopes('d', 1), null, false, null) $$, 'P0001', 'not_member',
  'but can''t write');
select throws_ok($$ select set_reaction(pg_temp.m(2), '👍') $$, 'P0001', 'not_member', 'or react');
select throws_ok($$ select get_group_members(pg_temp.g()) $$, 'P0001', 'not_found', 'nor see who is in it now');
reset role;
select pg_temp.act_as('b');
select is((select type from send_encrypted(pg_temp.m(4), pg_temp.g(), 1, pg_temp.envelopes('b', 1), null, false, null)), 'encrypted',
  'later messages are not locked for d');
select is(pg_temp.envelope_count(pg_temp.m(4), pg_temp.u('d')), 0, 'no envelope for d');
reset role;
select pg_temp.act_as('d');
select is((select count(*)::int from sync_messages(pg_temp.g(), 0) where id = pg_temp.m(4)), 0, 'd does not get what came after');
select is((select count(*)::int from sync_messages(pg_temp.g(), 0) where id = pg_temp.m(2)), 1, 'but keeps what came before');
select is((select count(*)::int from e2e_devices_of(array[pg_temp.u('b')])), 0, 'and can''t fetch the members'' keys any more');
reset role;
select pg_temp.act_as('a');
select lives_ok($$ select leave_group(pg_temp.g()) $$, 'the first admin leaves');
reset role;
select pg_temp.act_as('b');
select is((select is_admin from get_inbox() where conversation_id = pg_temp.g()), true, 'b is still admin');
select lives_ok($$ select leave_group(pg_temp.g()) $$, 'b leaves too');
reset role;
select is((select count(*)::int from private.conversation_members where conversation_id = pg_temp.g() and left_seq is null), 0, 'nobody is left');

-- The group full ---------------------------------------------------------------------------------------------
select is((select private.group_max()), 32, 'up to 32 people');

select * from finish();
rollback;
