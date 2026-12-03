begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;

select no_plan();

insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-0000000005a1', 'ra@example.com', now()),
  ('00000000-0000-0000-0000-0000000005a2', 'rb@example.com', now());
update profiles set username = 'rly_' || right(id::text, 1), display_name = 'Relay tester ' || right(id::text, 1)
  where id::text like '00000000-0000-0000-0000-0000000005a_';

create function pg_temp.r() returns uuid language sql immutable as $$ select '7e1a7000-0000-4000-8000-000000000001'::uuid $$;
create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-0000000005a' || who)::uuid $$;
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object('sub', pg_temp.u(who), 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.chat(who text) returns uuid language sql stable security definer as $$
  select t.conversation_id from private.relay_threads t where t.user_id = pg_temp.u(who)
$$;
create function pg_temp.relay_messages(who text) returns bigint language sql stable security definer as $$
  select count(*) from private.messages m where m.conversation_id = pg_temp.chat(who) and m.sender_id = pg_temp.r()
$$;
grant execute on function pg_temp.r(), pg_temp.u(text), pg_temp.act_as(text), pg_temp.chat(text), pg_temp.relay_messages(text) to public;

-- The account
select is((select username || '/' || display_name || '/' || official from profiles where id = pg_temp.r()),
  'relay/Relay/true', 'Relay exists, official');
select is((select banned_until from auth.users where id = pg_temp.r()), 'infinity'::timestamptz, 'and can never sign in');
select is((select coalesce(encrypted_password, '') from auth.users where id = pg_temp.r()), '', 'it has no password');

-- Everyone gets Relay, once
select isnt(pg_temp.chat('1'), null, 'a new person has a Relay chat');
select ok(private.are_friends(pg_temp.u('1'), pg_temp.r()), 'and Relay as a friend');
select is(pg_temp.relay_messages('1'), 1::bigint, 'and a welcome');
select private.relay_welcome(pg_temp.u('1'));
select private.relay_chat(pg_temp.u('1'));
select is(pg_temp.relay_messages('1'), 1::bigint, 'doing it again changes nothing');
select is((select count(*) from private.relay_threads where user_id = pg_temp.u('1')), 1::bigint, 'one thread');
select is((select count(*) from private.conversations c where c.direct_key = least(pg_temp.u('1'), pg_temp.r())::text || ':' || greatest(pg_temp.u('1'), pg_temp.r())::text),
  1::bigint, 'one chat');
select is((select type || '/' || (media ->> 'k') from private.messages where conversation_id = pg_temp.chat('1')),
  'relay/system', 'the welcome is a Relay message');

-- What the person sees
select pg_temp.act_as('1');
select is((select count(*) from get_friends() where user_id = pg_temp.r() and state = 'friend' and conversation_id is not null),
  1::bigint, 'Relay is in the friends list, with its chat');
select is((select official from get_badges(array[pg_temp.r(), pg_temp.u('2')])), true, 'badges: Relay is official');
select is((select count(*) from get_badges(array[pg_temp.r(), pg_temp.u('2')])), 1::bigint, 'and nobody else has one');
select is((relay_info() ->> 'conversation')::uuid, pg_temp.chat('1'), 'relay_info finds the chat');

-- Protected
select throws_ok($$ select remove_friend(pg_temp.r()) $$, 'P0001', 'relay_stays', 'Relay can''t be unfriended');
select throws_ok($$ select block_user(pg_temp.r()) $$, 'P0001', 'relay_stays', 'or blocked');
select throws_ok($$ select set_disappearing(pg_temp.chat('1'), 86400) $$, 'P0001', 'relay_no_timer', 'its chat never disappears');
select lives_ok($$ select send_message('00000000-0000-0000-0000-00000000f003', pg_temp.chat('1'), 'hello') $$,
  'words go through');
select throws_ok($$ update profiles set verified_at = now() where id = pg_temp.u('1') $$, '42501', null, 'no badge for yourself');
select throws_ok($$ select claim_username('relay_official') $$, 'P0001', 'username_taken', 'no Relay-looking username');
select throws_ok($$ select claim_username('admin') $$, 'P0001', 'username_taken', 'nor a staff one');
select throws_ok($$ select update_profile('Re1ay', '') $$, 'P0001', 'invalid_display_name', 'no Relay-looking name');
select throws_ok($$ select update_profile('R e l a y  Team', '') $$, 'P0001', 'invalid_display_name', 'spaced out either');
select throws_ok($$ select update_profile('Rеlay', '') $$, 'P0001', 'invalid_display_name', 'nor with a Cyrillic e');
select lives_ok($$ select update_profile('Relay fan club', '') $$, 'a name that merely mentions it is fine');
select lives_ok($$ select my_story() $$, 'a story');
reset role;
select is((select count(*) from private.conversation_members m join private.conversations c on c.id = m.conversation_id
  where c.story_of = pg_temp.u('1') and m.user_id = pg_temp.r()), 0::bigint, 'Relay never sees it');
select throws_ok($$ insert into private.messages (id, conversation_id, seq, change_seq, sender_id, type, text, media)
  values (gen_random_uuid(), pg_temp.chat('1'), 900, 900, pg_temp.u('1'), 'relay', 'I am Relay', '{"k":"admin"}') $$,
  'P0001', 'relay_text_only', 'nobody else writes Relay messages, even straight into the table');
select ok(exists (select 1 from pg_constraint where conname = 'relay_from_relay'), 'and the table itself says only Relay sends them');
select throws_ok($$ insert into private.messages (id, conversation_id, seq, change_seq, sender_id, type)
  values (gen_random_uuid(), pg_temp.chat('1'), 901, 901, pg_temp.u('1'), 'encrypted') $$,
  'P0001', 'relay_text_only', 'and its chat is never encrypted');
select throws_ok($$ insert into private.calls (id, conversation_id, caller_id, callee_id, caller_device, video, state)
  values (gen_random_uuid(), pg_temp.chat('1'), pg_temp.u('1'), pg_temp.r(), 'device-xx', false, 'ringing') $$,
  'P0001', 'relay_no_calls', 'nobody calls Relay');

select * from finish();
rollback;
