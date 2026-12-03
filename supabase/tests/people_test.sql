begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;

select no_plan();

-- These are about chats between people: their test users go without Relay (relay_test.sql covers it).
create function pg_temp.no_relay() returns trigger language plpgsql as $$
begin
  delete from private.conversations c using private.relay_threads t where t.user_id = new.id and c.id = t.conversation_id;
  delete from private.friends f where f.a = least(new.id, private.relay_id()) and f.b = greatest(new.id, private.relay_id());
  return null;
end $$;
create trigger zz_no_relay after insert on auth.users for each row execute function pg_temp.no_relay();

insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-00000000000a', 'ra@example.com', now()),
  ('00000000-0000-0000-0000-00000000000b', 'rb@example.com', now()),
  ('00000000-0000-0000-0000-00000000000c', 'rc@example.com', now());
update profiles set username = 'ppl_' || right(id::text, 1), display_name = 'User ' || right(id::text, 1)
  where id::text ~ '^00000000-0000-0000-0000-00000000000[abc]$';
update profiles set avatar_path = id || '/face.webp' where id::text ~ '^00000000-0000-0000-0000-00000000000a$';
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object(
    'sub', '00000000-0000-0000-0000-00000000000' || who, 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-00000000000' || who)::uuid $$;
create function pg_temp.m(n int) returns uuid language sql immutable as $$ select ('50000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
grant execute on function pg_temp.act_as(text), pg_temp.u(text), pg_temp.m(int) to public;
create temp table chat (id uuid);
grant all on chat to public;
create function pg_temp.c() returns uuid language sql stable as $$ select id from chat limit 1 $$;
grant execute on function pg_temp.c() to public;

select pg_temp.act_as('b');
select register_device('device-b-0001', 'Phone', '1.0', true);
reset role;
select pg_temp.act_as('a');
select register_device('device-a-0001', 'Phone', '1.0', true);
select touch_last_seen();
reset role;

-- Strangers ---------------------------------------------------------------------------------------
select pg_temp.act_as('a');
select throws_ok($$ select open_direct_conversation(pg_temp.u('b')) $$, 'P0001', 'not_friends', 'a stranger cannot be written to');
select throws_ok($$ select start_call(gen_random_uuid(), pg_temp.u('b'), false, 'phone-a-1') $$, 'P0001', 'not_friends', 'or called');
select is_empty($$ select * from get_inbox() $$, 'and no chat is left behind');

-- Asking -------------------------------------------------------------------------------------------
select is(add_friend(pg_temp.u('b')), 'requested', 'a asks b');
select is(add_friend(pg_temp.u('b')), 'requested', 'asking twice changes nothing');
select results_eq($$ select user_id, state from get_friends() $$, $$ values (pg_temp.u('b'), 'outgoing') $$, 'a sees the request going out');
select throws_ok($$ select add_friend(pg_temp.u('a')) $$, 'P0001', 'invalid_user', 'nobody befriends themselves');
select throws_ok($$ select answer_friend(pg_temp.u('b'), true) $$, 'P0001', 'not_found', 'a cannot answer their own request');
reset role;
select is((select count(*)::int from private.push_outbox where recipient_id = pg_temp.u('b') and kind = 'friend'), 1, 'b is told once');
select is((select payload ->> 'what' from private.push_outbox where recipient_id = pg_temp.u('b') and kind = 'friend'), 'request', 'that it is a request');
select is((select payload ->> 'senderAvatar' from private.push_outbox where recipient_id = pg_temp.u('b') and kind = 'friend'), pg_temp.u('a') || '/face.webp', 'with the sender''s picture');
select isnt_empty($$ select 1 from realtime.messages where topic = 'user:' || pg_temp.u('b') and event = 'friends' $$, 'b''s phones hear of it');
select pg_temp.act_as('b');
select results_eq($$ select user_id, state, username from get_friends() $$, $$ values (pg_temp.u('a'), 'incoming', 'ppl_a') $$, 'b sees who asked');
select is(get_last_seen(pg_temp.u('a')), null, 'b sees no last seen yet');
reset role;
select pg_temp.act_as('c');
select throws_ok($$ select answer_friend(pg_temp.u('a'), true) $$, 'P0001', 'not_found', 'an outsider cannot answer it');
select is_empty($$ select * from get_friends() $$, 'or see it');
reset role;

-- Cancelling and saying no -----------------------------------------------------------------------------
select pg_temp.act_as('a');
select lives_ok($$ select cancel_friend_request(pg_temp.u('b')) $$, 'a takes it back');
reset role;
select pg_temp.act_as('b');
select is_empty($$ select * from get_friends() $$, 'and it is gone for b');
reset role;
select pg_temp.act_as('a');
select is(add_friend(pg_temp.u('b')), 'requested', 'a asks again');
reset role;
select pg_temp.act_as('b');
select lives_ok($$ select answer_friend(pg_temp.u('a'), false) $$, 'b says no');
select is_empty($$ select * from get_friends() $$, 'it is gone');
reset role;
select pg_temp.act_as('a');
select is_empty($$ select * from get_friends() $$, 'and a sees nothing either');
select throws_ok($$ select open_direct_conversation(pg_temp.u('b')) $$, 'P0001', 'not_friends', 'they are still strangers');

-- Friends ------------------------------------------------------------------------------------------
select is(add_friend(pg_temp.u('b')), 'requested', 'a asks once more');
reset role;
select pg_temp.act_as('b');
select lives_ok($$ select answer_friend(pg_temp.u('a'), true) $$, 'b says yes');
select results_eq($$ select user_id, state from get_friends() $$, $$ values (pg_temp.u('a'), 'friend') $$, 'they are friends');
reset role;
select is((select payload ->> 'what' from private.push_outbox where recipient_id = pg_temp.u('a') and kind = 'friend'), 'accepted', 'a is told');
select pg_temp.act_as('a');
select results_eq($$ select user_id, state, conversation_id from get_friends() $$, $$ values (pg_temp.u('b'), 'friend', null::uuid) $$, 'a sees it, with no chat yet');
insert into chat select open_direct_conversation(pg_temp.u('b'));
select is((select accepted and other_accepted from get_inbox()), true, 'their chat needs no answer');
select is((select conversation_id from get_friends()), pg_temp.c(), 'and the friend list knows it');
select lives_ok($$ select send_message(pg_temp.m(1), pg_temp.c(), 'hello friend') $$, 'a writes');
select is(private.may_send('conversation:' || pg_temp.c(), 'broadcast'), true, 'typing works');
select lives_ok($$ select start_call('60000000-0000-0000-0000-000000000001', pg_temp.u('b'), false, 'phone-a-1') $$, 'calls work');
select end_call('60000000-0000-0000-0000-000000000001');
reset role;
select pg_temp.act_as('b');
select isnt_empty($$ select * from get_inbox() $$, 'b has the chat');
select lives_ok($$ select send_message(pg_temp.m(2), pg_temp.c(), 'hi') $$, 'and answers');
select isnt(get_last_seen(pg_temp.u('a')), null, 'last seen is shown');
reset role;

-- Removed ------------------------------------------------------------------------------------------
select pg_temp.act_as('a');
select lives_ok($$ select remove_friend(pg_temp.u('b')) $$, 'a removes b');
select is_empty($$ select * from get_friends() $$, 'b is no longer a friend');
select isnt_empty($$ select * from page_messages(pg_temp.c(), null) $$, 'the chat can still be read');
select is(open_direct_conversation(pg_temp.u('b')), pg_temp.c(), 'and opened');
select throws_ok($$ select send_message(pg_temp.m(3), pg_temp.c(), 'x') $$, 'P0001', 'not_friends', 'but not written in');
select throws_ok($$ select start_call(gen_random_uuid(), pg_temp.u('b'), false, 'phone-a-1') $$, 'P0001', 'not_accepted', 'or called');
select is(private.may_send('conversation:' || pg_temp.c(), 'broadcast'), false, 'or typed in');
reset role;
select pg_temp.act_as('b');
select throws_ok($$ select send_message(pg_temp.m(4), pg_temp.c(), 'x') $$, 'P0001', 'not_friends', 'by either of them');
select is(add_friend(pg_temp.u('a')), 'requested', 'b asks again');
reset role;
select pg_temp.act_as('a');
select is(add_friend(pg_temp.u('b')), 'friends', 'and a adding b back makes them friends');
select lives_ok($$ select send_message(pg_temp.m(5), pg_temp.c(), 'back') $$, 'the chat works again');
reset role;

-- Blocking -----------------------------------------------------------------------------------------
select pg_temp.act_as('c');
select is(add_friend(pg_temp.u('a')), 'requested', 'c asks a');
reset role;
select pg_temp.act_as('a');
select block_user(pg_temp.u('c'));
select is((select count(*)::int from get_friends() where user_id = pg_temp.u('c')), 0, 'blocking drops the request');
select throws_ok($$ select add_friend(pg_temp.u('c')) $$, 'P0001', 'blocked', 'and nobody blocked can be asked');
select unblock_user(pg_temp.u('c'));
reset role;

-- HD -----------------------------------------------------------------------------------------------
reset role;
insert into private.uploads (path, user_id, size, mime, done) select pg_temp.c() || '/' || pg_temp.u('a') || '/' || pg_temp.m(60 + n) || '/photo',
  pg_temp.u('a'), 1000, 'image/jpeg', true from generate_series(1, 2) n;
select pg_temp.act_as('a');
select is((select media -> 'hd' from send_media_message(pg_temp.m(61), pg_temp.c(), 'image', jsonb_build_object(
  'path', pg_temp.c() || '/' || pg_temp.u('a') || '/' || pg_temp.m(61) || '/photo', 'hd', true))), 'true'::jsonb, 'an HD photo says so');
select is((select media ? 'hd' from send_media_message(pg_temp.m(62), pg_temp.c(), 'image', jsonb_build_object(
  'path', pg_temp.c() || '/' || pg_temp.u('a') || '/' || pg_temp.m(62) || '/photo', 'hd', 'evil'))), false, 'nothing else gets in that way');
reset role;

-- Private names ------------------------------------------------------------------------------------
select pg_temp.act_as('b');
select lives_ok($$ select set_nickname(pg_temp.c(), E'  Best\n Friend ') $$, 'b names a');
select is((select nickname from get_inbox()), 'Best Friend', 'and sees the name');
select is((select other_display_name from get_inbox()), 'User a', 'next to the real one');
select throws_ok($$ select set_nickname(pg_temp.c(), repeat('x', 51)) $$, 'P0001', 'invalid_nickname', 'not too long');
select is((select peer_display_name from get_calls(1)), 'Best Friend', 'calls show it');
reset role;
select pg_temp.act_as('a');
select is((select nickname from get_inbox()), null, 'a never sees it');
select is((select count(*)::int from get_inbox() g where to_jsonb(g)::text like '%Best Friend%'), 0, 'anywhere in the chat list');
select is((select peer_display_name from get_calls(1)), 'User b', 'or in calls');
select send_message(pg_temp.m(40), pg_temp.c(), 'named');
select start_call('60000000-0000-0000-0000-000000000002', pg_temp.u('b'), false, 'phone-a-1');
select end_call('60000000-0000-0000-0000-000000000002');
reset role;
select is((select payload ->> 'senderName' from private.push_outbox where dedupe_key like 'message:' || pg_temp.m(40) || '%'), 'Best Friend', 'b''s notification uses it');
select is((select payload ->> 'callerName' from private.push_outbox where dedupe_key = 'call:60000000-0000-0000-0000-000000000002'), 'Best Friend', 'also for calls');
select is((select payload ->> 'callerAvatar' from private.push_outbox where dedupe_key = 'call:60000000-0000-0000-0000-000000000002'), pg_temp.u('a') || '/face.webp', 'with the picture');
select is((select count(*)::int from private.push_outbox where recipient_id = pg_temp.u('a') and payload::text like '%Best Friend%'), 0, 'and a''s never do');
select is((select count(*)::int from private.push_outbox where kind not in ('message', 'call', 'call_over', 'read', 'unsent', 'friend')), 0, 'renaming notifies nobody');
select pg_temp.act_as('b');
select set_nickname(pg_temp.c(), '   ');
select is((select nickname from get_inbox()), null, 'an empty name removes it');
reset role;

-- An answer from an older app ------------------------------------------------------------------------
-- A message request still waiting from before friends, as the change turned it into.
delete from chat;
insert into private.conversations (direct_key, created_by, last_message_at)
  values (least(pg_temp.u('b'), pg_temp.u('c'))::text || ':' || greatest(pg_temp.u('b'), pg_temp.u('c'))::text, pg_temp.u('c'), now());
insert into chat select id from private.conversations where direct_key = least(pg_temp.u('b'), pg_temp.u('c'))::text || ':' || greatest(pg_temp.u('b'), pg_temp.u('c'))::text;
insert into private.conversation_members (conversation_id, user_id, accepted) values (pg_temp.c(), pg_temp.u('c'), true), (pg_temp.c(), pg_temp.u('b'), false);
insert into private.friend_requests (sender_id, recipient_id) values (pg_temp.u('c'), pg_temp.u('b'));
select pg_temp.act_as('b');
select lives_ok($$ select accept_request(pg_temp.c()) $$, 'accepting the old way');
select is((select state from get_friends() where user_id = pg_temp.u('c')), 'friend', 'makes them friends');
reset role;

select * from finish();
rollback;
