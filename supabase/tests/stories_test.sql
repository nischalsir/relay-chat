begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;

select no_plan();

insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-00000000002a', 'sa@example.com', now()),
  ('00000000-0000-0000-0000-00000000002b', 'sb@example.com', now()),
  ('00000000-0000-0000-0000-00000000002c', 'sc@example.com', now()),
  ('00000000-0000-0000-0000-00000000002d', 'sd@example.com', now());
update profiles set username = 'sto_' || right(id::text, 1), display_name = 'Story ' || upper(right(id::text, 1))
  where id::text ~ '^00000000-0000-0000-0000-00000000002[a-d]$';

create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-00000000002' || who)::uuid $$;
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object('sub', pg_temp.u(who), 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.m(n int) returns uuid language sql immutable as $$ select ('72000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
create function pg_temp.befriend(x text, y text) returns void language sql security definer as $$
  insert into private.friends (a, b) values (least(pg_temp.u(x), pg_temp.u(y)), greatest(pg_temp.u(x), pg_temp.u(y)))
$$;
create function pg_temp.unfriend(x text, y text) returns void language sql security definer as $$
  delete from private.friends where a = least(pg_temp.u(x), pg_temp.u(y)) and b = greatest(pg_temp.u(x), pg_temp.u(y))
$$;
create function pg_temp.phone(who text, device int, lvl int) returns void language sql security definer as $$
  insert into private.e2e_devices (user_id, device_id, registration_id, identity_key, signed_prekey_id, signed_prekey,
    signed_prekey_signature, kyber_prekey_id, kyber_prekey, kyber_prekey_signature, level)
  values (pg_temp.u(who), device, 1, repeat('k', 44), 1, repeat('s', 44), repeat('g', 88), 1, repeat('q', 1100), repeat('g', 88), lvl)
$$;
-- One envelope for every phone in a story that can see stories, but the sender's.
create function pg_temp.envelopes(story uuid, sender text, device int) returns jsonb language sql stable security definer as $$
  select coalesce(jsonb_agg(jsonb_build_object('user', d.user_id, 'device', d.device_id, 'kind', 2, 'body', 'x')), '[]')
  from private.e2e_devices d join private.conversation_members m on m.user_id = d.user_id
  where m.conversation_id = story and d.level >= 5 and not (d.user_id = pg_temp.u(sender) and d.device_id = device)
$$;
create function pg_temp.pushes(message uuid) returns int language sql stable security definer as $$
  select count(*)::int from private.push_outbox p where p.payload ->> 'messageId' = message::text
$$;
grant execute on function pg_temp.u(text), pg_temp.act_as(text), pg_temp.m(int), pg_temp.envelopes(uuid, text, int),
  pg_temp.pushes(uuid) to public;

select pg_temp.befriend('a', 'b');
select pg_temp.befriend('a', 'c');
select pg_temp.phone('a', 1, 5);
select pg_temp.phone('b', 1, 5);
select pg_temp.phone('c', 1, 3);
select pg_temp.phone('d', 1, 5);
-- b gets pushes, to show stories send none.
select pg_temp.act_as('b');
select register_device('device-story-b1', 'Phone', '1.0', true);
reset role;

-- a's story -----------------------------------------------------------------------------------------------
select pg_temp.act_as('a');
select isnt(my_story(), null, 'a story is made');
reset role;
create temp table story on commit drop as select c.id from private.conversations c where c.story_of = pg_temp.u('a');
grant select on story to public;
select pg_temp.act_as('a');
select is(my_story(), (select id from story), 'one story each');
select is((select count(*)::int from get_stories() where conversation_id = (select id from story)), 1, 'a sees their own story');
select is((select count(*)::int from get_inbox() where conversation_id = (select id from story)), 0, 'not in the chat list');
select is((select cardinality(member_ids) from get_stories() where conversation_id = (select id from story)), 3, 'a knows who sees it');
select throws_ok($$ select send_text(pg_temp.m(1), (select id from story), 'readable', null, null) $$, 'P0001', 'not_allowed',
  'only encrypted');
select throws_ok($$ select send_encrypted(pg_temp.m(1), (select id from story), 1,
    '[{"user": "00000000-0000-0000-0000-00000000002c", "device": 1, "kind": 2, "body": "x"}]'::jsonb, null, false, null) $$,
  'P0001', 'devices_changed', 'not to phones that can''t see stories');
select is((select type from send_encrypted(pg_temp.m(1), (select id from story), 1, pg_temp.envelopes((select id from story), 'a', 1), null, false, null)),
  'encrypted', 'a posts');
select isnt((select expires_at from sync_messages((select id from story), 0) where id = pg_temp.m(1)), null, 'it goes away');
select ok((select expires_at from sync_messages((select id from story), 0) where id = pg_temp.m(1)) between now() + interval '23 hours' and clock_timestamp() + interval '24 hours',
  'within a day');
reset role;
select is(pg_temp.pushes(pg_temp.m(1)), 0, 'no pushes for stories');

-- Friends see it; others don't ----------------------------------------------------------------------------
select pg_temp.act_as('b');
select is((select other_user_id from get_stories() where conversation_id = (select id from story)), pg_temp.u('a'), 'b sees a''s story');
select is((select count(*)::int from get_inbox() where conversation_id = (select id from story)), 0, 'not as a chat');
select is((select member_ids from get_stories() where conversation_id = (select id from story)), null, 'b isn''t told who else sees it');
select is((select count(*)::int from sync_messages((select id from story), 0) where id = pg_temp.m(1)), 1, 'and gets it');
select throws_ok($$ select send_encrypted(pg_temp.m(2), (select id from story), 1, pg_temp.envelopes((select id from story), 'b', 1), null, false, null) $$,
  'P0001', 'not_allowed', 'only a posts in a''s story');
select mark_read((select id from story), 1);
reset role;
select pg_temp.act_as('d');
select is((select count(*)::int from get_stories() where conversation_id = (select id from story)), 0, 'd is no friend of a');
reset role;

-- Seen by ---------------------------------------------------------------------------------------------------
select pg_temp.act_as('a');
select isnt((select read_at from group_message_info(pg_temp.m(1)) where user_id = pg_temp.u('b')), null, 'a sees b saw it');
reset role;

-- New friends join; old ones leave ----------------------------------------------------------------------------
select pg_temp.befriend('a', 'd');
select pg_temp.act_as('d');
select is((select count(*)::int from get_stories() where conversation_id = (select id from story)), 1, 'a new friend sees it');
reset role;
select pg_temp.unfriend('a', 'b');
select pg_temp.act_as('b');
select is((select count(*)::int from get_stories() where conversation_id = (select id from story)), 0, 'an old friend doesn''t');
select throws_ok($$ select * from sync_messages((select id from story), 0) $$, 'P0001', 'not_found', 'nor can fetch it');
reset role;

-- A story with no one to see it yet still posts.
select pg_temp.act_as('c');
select lives_ok($$ select my_story() $$, 'c has a story too');
reset role;
select pg_temp.unfriend('a', 'c');
select pg_temp.act_as('c');
select is((select type from send_encrypted(pg_temp.m(3), my_story(), 1, '[]'::jsonb, null, false, null)), 'encrypted', 'with nobody to see it yet');
reset role;

select * from finish();
rollback;
