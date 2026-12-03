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

-- These people have accepted each other; requests have their own test.
create function pg_temp.accept_everyone() returns trigger language plpgsql as $$ begin new.accepted := true; return new; end $$;
create trigger accept_everyone before insert on private.conversation_members for each row execute function pg_temp.accept_everyone();

-- And are friends (friends have their own test).
create function pg_temp.befriend_everyone() returns trigger language plpgsql as $$
begin
  insert into private.friends (a, b) select least(new.id, u.id), greatest(new.id, u.id) from auth.users u
    where u.id <> new.id and u.id::text like '00000000-0000-0000-0000-%' on conflict do nothing;
  return null;
end $$;
create trigger befriend_everyone after insert on auth.users for each row execute function pg_temp.befriend_everyone();

-- a and b talk; c is an outsider; d is unconfirmed; e has no username.
insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-00000000000a', 'ma@example.com', now()),
  ('00000000-0000-0000-0000-00000000000b', 'mb@example.com', now()),
  ('00000000-0000-0000-0000-00000000000c', 'mc@example.com', now()),
  ('00000000-0000-0000-0000-00000000000d', 'md@example.com', null),
  ('00000000-0000-0000-0000-00000000000e', 'me@example.com', now());
update profiles set username = 'msg_' || right(id::text, 1), display_name = 'User ' || right(id::text, 1)
  where id::text ~ '^00000000-0000-0000-0000-00000000000[abcd]$';

create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object(
    'sub', '00000000-0000-0000-0000-00000000000' || who, 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.u(who text) returns uuid language sql immutable as
  $$ select ('00000000-0000-0000-0000-00000000000' || who)::uuid $$;
create function pg_temp.m(n int) returns uuid language sql immutable as
  $$ select ('10000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
grant execute on function pg_temp.act_as(text), pg_temp.u(text), pg_temp.m(int) to public;
create temp table chat (id uuid);
grant all on chat to public;

-- Structure ----------------------------------------------------------------------------------------
select is_empty(
  $$ select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace
     where n.nspname = 'private' and c.relkind = 'r' and has_table_privilege('authenticated', c.oid, 'select') $$,
  'private tables cannot be read directly');

-- Opening ------------------------------------------------------------------------------------------
select pg_temp.act_as('a');
select lives_ok($$ insert into chat select open_direct_conversation(pg_temp.u('b')) $$, 'a opens a chat with b');
select is(open_direct_conversation(pg_temp.u('b')), (select id from chat), 'opening again returns the same chat');
select throws_ok($$ select open_direct_conversation(pg_temp.u('a')) $$, 'P0001', 'invalid_user', 'not with yourself');
select throws_ok($$ select open_direct_conversation(pg_temp.u('e')) $$, 'P0001', 'not_found', 'not with someone without a username');
select throws_ok($$ select open_direct_conversation(gen_random_uuid()) $$, 'P0001', 'not_found', 'not with nobody');
select is((select count(*)::int from get_inbox()), 1, 'the opener sees the empty chat');
reset role;
select pg_temp.act_as('b');
select is(open_direct_conversation(pg_temp.u('a')), (select id from chat), 'b gets the same chat');
reset role;
select pg_temp.act_as('d');
select throws_ok($$ select open_direct_conversation(pg_temp.u('a')) $$, 'P0001', 'email_not_verified', 'unconfirmed cannot open');
select throws_ok($$ select * from get_inbox() $$, 'P0001', 'email_not_verified', 'unconfirmed has no inbox');
reset role;
set local role anon;
select throws_ok($$ select * from get_inbox() $$, '42501', null, 'anon has no inbox');

-- Sending ------------------------------------------------------------------------------------------
reset role;
select pg_temp.act_as('a');
select is((select seq from send_message(pg_temp.m(1), (select id from chat), 'hello')), 1::bigint, 'the first message is number 1');
select is((select seq from send_message(pg_temp.m(1), (select id from chat), 'hello')), 1::bigint, 'sending again is not a new message');
select is((select seq from send_message(pg_temp.m(2), (select id from chat), 'two', pg_temp.m(1))), 2::bigint, 'replies are numbered in order');
select throws_ok($$ select send_message(pg_temp.m(3), (select id from chat), '   ') $$, 'P0001', 'invalid_text', 'blank is rejected');
select throws_ok($$ select send_message(pg_temp.m(3), (select id from chat), null) $$, 'P0001', 'invalid_text', 'null is rejected');
select throws_ok($$ select send_message(pg_temp.m(3), (select id from chat), repeat('x', 4001)) $$, 'P0001', 'invalid_text', 'too long is rejected');
select throws_ok($$ select send_message(pg_temp.m(3), (select id from chat), 'x', pg_temp.m(99)) $$, 'P0001', 'invalid_reply', 'a reply needs a real message');
select throws_ok($$ select send_message(null, (select id from chat), 'x') $$, 'P0001', 'invalid_message', 'an ID is needed');
reset role;
select pg_temp.act_as('c');
select throws_ok($$ select send_message(pg_temp.m(3), (select id from chat), 'x') $$, 'P0001', 'not_found', 'an outsider cannot send');
select throws_ok($$ select * from sync_messages((select id from chat), 0) $$, 'P0001', 'not_found', 'an outsider cannot sync');
select throws_ok($$ select * from page_messages((select id from chat), null) $$, 'P0001', 'not_found', 'an outsider cannot page');
select throws_ok($$ select set_reaction(pg_temp.m(1), '+') $$, 'P0001', 'not_found', 'an outsider cannot react');
select throws_ok($$ select edit_message(pg_temp.m(1), 'x') $$, 'P0001', 'not_found', 'an outsider cannot edit');
select throws_ok($$ select unsend_message(pg_temp.m(1)) $$, 'P0001', 'not_found', 'an outsider cannot unsend');
select throws_ok($$ select hide_message(pg_temp.m(1)) $$, 'P0001', 'not_found', 'an outsider cannot hide');
select throws_ok($$ select mark_read((select id from chat), 1) $$, 'P0001', 'not_found', 'an outsider cannot mark read');
select throws_ok($$ select mark_delivered((select id from chat), 1) $$, 'P0001', 'not_found', 'an outsider cannot mark delivered');
select throws_ok($$ select set_conversation_state((select id from chat), true, false, null) $$, 'P0001', 'not_found', 'an outsider cannot pin');
select lives_ok($$ insert into chat select open_direct_conversation(pg_temp.u('a')) $$, 'c opens their own chat with a');
select throws_ok(
  $$ select send_message(pg_temp.m(1), (select id from chat offset 1), 'steal') $$, 'P0001', 'invalid_message',
  'an ID in use elsewhere is rejected');
select throws_ok(
  $$ select send_message(pg_temp.m(4), (select id from chat offset 1), 'x', pg_temp.m(1)) $$, 'P0001', 'invalid_reply',
  'a reply cannot reach into another chat');
reset role;
delete from chat where id <> (select id from private.conversations where direct_key =
  '00000000-0000-0000-0000-00000000000a:00000000-0000-0000-0000-00000000000b');

-- Reading ------------------------------------------------------------------------------------------
select pg_temp.act_as('b');
select is((select unread_count from get_inbox()), 2, 'b has two unread');
select is((select last_message ->> 'text' from get_inbox()), 'two', 'the inbox shows the newest message');
select is((select other_username from get_inbox()), 'msg_a', 'the inbox shows who');
select results_eq($$ select text from page_messages((select id from chat), null) $$, $$ values ('two'), ('hello') $$, 'newest first');
select results_eq($$ select text from page_messages((select id from chat), 2) $$, $$ values ('hello') $$, 'paging goes back');
select results_eq($$ select text from sync_messages((select id from chat), 1) $$, $$ values ('two') $$, 'sync returns what changed');
select lives_ok($$ select mark_delivered((select id from chat), 2) $$, 'b marks delivered');
reset role;
select pg_temp.act_as('a');
select results_eq($$ select other_delivered_seq, other_read_seq from get_inbox() where conversation_id = (select id from chat) $$,
  $$ values (2::bigint, 0::bigint) $$, 'a sees delivered, not read');
reset role;
select pg_temp.act_as('b');
select lives_ok($$ select mark_read((select id from chat), 1) $$, 'b reads the first');
select is((select unread_count from get_inbox()), 1, 'one unread is left');
select lives_ok($$ select mark_read((select id from chat), 999999) $$, 'reading beyond the end is capped');
select lives_ok($$ select mark_read((select id from chat), 1) $$, 'reading backwards is ignored');
select is((select unread_count from get_inbox()), 0, 'nothing is unread');
reset role;
select pg_temp.act_as('a');
select is((select other_read_seq from get_inbox() where conversation_id = (select id from chat)), 2::bigint, 'a sees read, capped at the newest');
select is((select unread_count from get_inbox() where conversation_id = (select id from chat)), 0, 'own messages are never unread');

-- Read receipts off --------------------------------------------------------------------------------
select send_message(pg_temp.m(5), (select id from chat), 'secretly read');
reset role;
select pg_temp.act_as('b');
select update_settings(true, true, true, true, false);
select mark_read((select id from chat), 999);
select is((select unread_count from get_inbox()), 0, 'unread clears with receipts off');
reset role;
select pg_temp.act_as('a');
select is((select other_read_seq from get_inbox() where conversation_id = (select id from chat)), 2::bigint, 'but a is not told');
reset role;
select pg_temp.act_as('b');
select update_settings(true, true, true, true, true);

-- Sending does not mark older messages read --------------------------------------------------------
reset role;
select pg_temp.act_as('a');
select send_message(pg_temp.m(6), (select id from chat), 'unseen by b');
reset role;
select pg_temp.act_as('b');
select send_message(pg_temp.m(7), (select id from chat), 'queued offline');
select is((select unread_count from get_inbox()), 1, 'b still has the unseen message');

-- Editing ------------------------------------------------------------------------------------------
select throws_ok($$ select edit_message(pg_temp.m(6), 'hacked') $$, 'P0001', 'not_allowed', 'b cannot edit a''s message');
reset role;
select pg_temp.act_as('a');
select lives_ok($$ select edit_message(pg_temp.m(6), '  edited ') $$, 'a edits their message');
select is((select text from sync_messages((select id from chat), 0) where id = pg_temp.m(6)), 'edited', 'the edit is trimmed and synced');
select isnt((select edited_at from sync_messages((select id from chat), 0) where id = pg_temp.m(6)), null, 'and marked as edited');
select throws_ok($$ select edit_message(pg_temp.m(6), '') $$, 'P0001', 'invalid_text', 'not to nothing');
reset role;
update private.messages set sent_at = now() - interval '25 hours' where id = pg_temp.m(6);
select pg_temp.act_as('a');
select throws_ok($$ select edit_message(pg_temp.m(6), 'late') $$, 'P0001', 'not_allowed', 'not after 24 hours');

-- Reactions ----------------------------------------------------------------------------------------
select lives_ok($$ select set_reaction(pg_temp.m(7), '👍') $$, 'a reacts');
select lives_ok($$ select set_reaction(pg_temp.m(7), '❤️') $$, 'a changes the reaction');
reset role;
select pg_temp.act_as('b');
select lives_ok($$ select set_reaction(pg_temp.m(7), '❤️') $$, 'b reacts too');
select is((select reactions from sync_messages((select id from chat), 0) where id = pg_temp.m(7)),
  jsonb_build_object('❤️', jsonb_build_array(pg_temp.u('a'), pg_temp.u('b'))), 'reactions are grouped');
select lives_ok($$ select set_reaction(pg_temp.m(7), null) $$, 'b removes theirs');
select is((select reactions from sync_messages((select id from chat), 0) where id = pg_temp.m(7)),
  jsonb_build_object('❤️', jsonb_build_array(pg_temp.u('a'))), 'only a''s is left');
select throws_ok($$ select set_reaction(pg_temp.m(7), repeat('x', 33)) $$, 'P0001', 'invalid_emoji', 'a reaction is short');

-- Hide for me --------------------------------------------------------------------------------------
select lives_ok($$ select hide_message(pg_temp.m(1)) $$, 'b deletes a message for themselves');
select is((select hidden from sync_messages((select id from chat), 0) where id = pg_temp.m(1)), true, 'it is hidden for b');
select is((select text from sync_messages((select id from chat), 0) where id = pg_temp.m(1)), null, 'and its text is not sent');
reset role;
select pg_temp.act_as('a');
select is((select text from sync_messages((select id from chat), 0) where id = pg_temp.m(1)), 'hello', 'a still has it');

-- Unsend -------------------------------------------------------------------------------------------
select send_message(pg_temp.m(8), (select id from chat), 'oops');
reset role;
select pg_temp.act_as('b');
select throws_ok($$ select unsend_message(pg_temp.m(8)) $$, 'P0001', 'not_allowed', 'b cannot unsend a''s message');
select send_message(pg_temp.m(9), (select id from chat), 'what?', pg_temp.m(8));
select set_reaction(pg_temp.m(8), '😮');
select is((select unread_count from get_inbox()), 2, 'b has two unread before the unsend');
reset role;
create temp table mark as select change_counter from private.conversations where id = (select id from chat);
grant select on mark to public;
select pg_temp.act_as('a');
select lives_ok($$ select unsend_message(pg_temp.m(8)) $$, 'a unsends');
select lives_ok($$ select unsend_message(pg_temp.m(8)) $$, 'unsending twice is fine');
reset role;
select is((select text from private.messages where id = pg_temp.m(8)), null, 'the text is gone from the database');
select is_empty($$ select 1 from private.message_reactions where message_id = pg_temp.m(8) $$, 'and its reactions');
select pg_temp.act_as('b');
select is((select deleted_at is not null and text is null and reactions = '{}' from sync_messages((select id from chat), (select change_counter from mark)) where id = pg_temp.m(8)),
  true, 'b''s device is told through sync');
select is((select unread_count from get_inbox()), 1, 'it no longer counts as unread');
select throws_ok($$ select set_reaction(pg_temp.m(8), '👍') $$, 'P0001', 'not_allowed', 'no reacting to it');
select is((select reply_text from sync_messages((select id from chat), 0) where id = pg_temp.m(9)), null, 'a reply does not quote it');
select is((select reply_to_id from sync_messages((select id from chat), 0) where id = pg_temp.m(9)), pg_temp.m(8), 'but still points to it');
reset role;
select pg_temp.act_as('a');
select throws_ok($$ select edit_message(pg_temp.m(8), 'back') $$, 'P0001', 'not_allowed', 'it cannot be edited back');
select is((select count(*)::int from send_message(pg_temp.m(8), (select id from chat), 'oops') where deleted_at is not null), 1,
  'a late retry does not bring it back');
reset role;
update private.messages set sent_at = now() - interval '400 days' where id = pg_temp.m(5);
select pg_temp.act_as('a');
select lives_ok($$ select unsend_message(pg_temp.m(5)) $$, 'there is no time limit');
select send_message(pg_temp.m(10), (select id from chat), 'newest');
select unsend_message(pg_temp.m(10));
reset role;
select pg_temp.act_as('b');
select is((select last_message ->> 'text' from get_inbox()), null, 'an unsent newest message shows no text in the inbox');

-- Own state ----------------------------------------------------------------------------------------
select lives_ok($$ select set_conversation_state((select id from chat), true, true, '2100-01-01') $$, 'b pins, archives and mutes');
select results_eq($$ select pinned, archived from get_inbox() $$, $$ values (true, true) $$, 'it is stored');
reset role;
select pg_temp.act_as('a');
select results_eq($$ select pinned, archived from get_inbox() where conversation_id = (select id from chat) $$, $$ values (false, false) $$, 'only for b');

-- Last seen ----------------------------------------------------------------------------------------
select is(get_last_seen(pg_temp.u('b')), null, 'unknown at first');
reset role;
select pg_temp.act_as('b');
select lives_ok($$ select touch_last_seen() $$, 'b is seen');
reset role;
select pg_temp.act_as('a');
select isnt(get_last_seen(pg_temp.u('b')), null, 'a can see when');
reset role;
select pg_temp.act_as('e');
select is(get_last_seen(pg_temp.u('b')), null, 'a stranger cannot');
reset role;
select pg_temp.act_as('b');
select update_settings(true, true, true, false, true);
select touch_last_seen();
reset role;
select pg_temp.act_as('a');
select is(get_last_seen(pg_temp.u('b')), null, 'turning it off removes it');
reset role;
select pg_temp.act_as('b');
select update_settings(true, true, true, true, true);
select touch_last_seen();

-- Blocking -----------------------------------------------------------------------------------------
select block_user(pg_temp.u('a'));
reset role;
select pg_temp.act_as('a');
select throws_ok($$ select send_message(pg_temp.m(11), (select id from chat), 'x') $$, 'P0001', 'blocked', 'the blocked cannot send');
select throws_ok($$ select set_reaction(pg_temp.m(7), '👍') $$, 'P0001', 'blocked', 'or react');
select throws_ok($$ select edit_message(pg_temp.m(2), 'x') $$, 'P0001', 'blocked', 'or edit');
select throws_ok($$ select open_direct_conversation(pg_temp.u('b')) $$, 'P0001', 'blocked', 'or open');
select is(get_last_seen(pg_temp.u('b')), null, 'or see last seen');
select lives_ok($$ select unsend_message(pg_temp.m(2)) $$, 'but can still unsend');
select isnt_empty($$ select * from page_messages((select id from chat), null) $$, 'and keeps the history');
reset role;
select pg_temp.act_as('b');
select throws_ok($$ select send_message(pg_temp.m(11), (select id from chat), 'x') $$, 'P0001', 'blocked', 'the blocker cannot send either');
select unblock_user(pg_temp.u('a'));
-- Blocking ended their friendship; they add each other again.
select is(add_friend(pg_temp.u('a')), 'requested', 'after unblocking they are not friends until they add each other again');
reset role;
select pg_temp.act_as('a');
select is(add_friend(pg_temp.u('b')), 'friends', 'adding back someone who asked makes friends');
reset role;
select pg_temp.act_as('b');

-- Realtime -----------------------------------------------------------------------------------------
create function pg_temp.can(topic text, kind text, verb text) returns boolean language plpgsql as $$
declare ok boolean := false;
begin
  perform set_config('realtime.topic', topic, true);
  if verb = 'send' then
    begin
      insert into realtime.messages (topic, extension) values (topic, kind);
      ok := true;
    exception when insufficient_privilege then ok := false;
    end;
    return ok;
  end if;
  return exists (select 1 from realtime.messages m where m.extension = kind and m.topic = $1);
end $$;
grant execute on function pg_temp.can(text, text, text) to public;
reset role;
insert into realtime.messages (topic, extension) select t, e from
  unnest(array['user:' || pg_temp.u('a'), 'conversation:' || (select id from chat), 'presence:' || pg_temp.u('a'), 'user:nonsense']) t,
  unnest(array['broadcast', 'presence']) e;
select pg_temp.act_as('a');
select ok(pg_temp.can('user:' || pg_temp.u('a'), 'broadcast', 'receive'), 'a receives their own hints');
select ok(not pg_temp.can('user:' || pg_temp.u('a'), 'broadcast', 'send'), 'clients cannot send hints');
select ok(pg_temp.can('conversation:' || (select id from chat), 'broadcast', 'receive'), 'members receive typing');
select ok(pg_temp.can('conversation:' || (select id from chat), 'broadcast', 'send'), 'members send typing');
select ok(pg_temp.can('presence:' || pg_temp.u('a'), 'presence', 'send'), 'a tracks their own presence');
reset role;
select pg_temp.act_as('b');
select ok(not pg_temp.can('user:' || pg_temp.u('a'), 'broadcast', 'receive'), 'b cannot receive a''s hints');
select ok(pg_temp.can('presence:' || pg_temp.u('a'), 'presence', 'receive'), 'a contact sees presence');
select ok(not pg_temp.can('presence:' || pg_temp.u('a'), 'presence', 'send'), 'nobody can pretend to be a');
reset role;
select pg_temp.act_as('e');
select ok(not pg_temp.can('conversation:' || (select id from chat), 'broadcast', 'receive'), 'an outsider gets no typing');
select ok(not pg_temp.can('conversation:' || (select id from chat), 'broadcast', 'send'), 'an outsider sends no typing');
select ok(not pg_temp.can('presence:' || pg_temp.u('a'), 'presence', 'receive'), 'a stranger gets no presence');
select ok(not pg_temp.can('user:nonsense', 'broadcast', 'receive'), 'a malformed topic is refused, not an error');
reset role;
select pg_temp.act_as('a');
select update_settings(true, true, true, false, true);
reset role;
select pg_temp.act_as('b');
select ok(not pg_temp.can('presence:' || pg_temp.u('a'), 'presence', 'receive'), 'hiding last seen hides presence');
reset role;
select isnt_empty(
  $$ select 1 from realtime.messages where topic = 'user:' || pg_temp.u('b') and event = 'message' $$, 'a send queues a hint for b');
select is_empty(
  $$ select 1 from realtime.messages where topic like 'user:%' and payload::text ~ '(hello|oops|newest|edited)' $$,
  'hints carry no message text');

-- Rate limit ---------------------------------------------------------------------------------------
delete from private.messages where sender_id = pg_temp.u('b');
select pg_temp.act_as('b');
do $$ begin for i in 1..20 loop perform send_message(pg_temp.m(100 + i), (select id from chat), 'spam'); end loop; end $$;
select throws_ok($$ select send_message(pg_temp.m(121), (select id from chat), 'spam') $$, 'P0001', 'rate_limited', 'the 21st in ten seconds is refused');
select lives_ok($$ select send_message(pg_temp.m(120), (select id from chat), 'spam') $$, 'a retry of a sent one is not');

-- Account deletion ---------------------------------------------------------------------------------
reset role;
delete from auth.users where id = pg_temp.u('b');
select pg_temp.act_as('a');
select isnt_empty($$ select 1 from page_messages((select id from chat), null) where sender_id is null $$, 'a keeps the messages, without a sender');
select is((select other_user_id from get_inbox() where conversation_id = (select id from chat)), null, 'the other person is gone');
select throws_ok($$ select send_message(pg_temp.m(200), (select id from chat), 'anyone?') $$, 'P0001', 'not_found', 'nobody to send to');

select * from finish();
rollback;
