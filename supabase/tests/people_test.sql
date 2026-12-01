begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;

select no_plan();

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

-- A new person writes ------------------------------------------------------------------------------
select pg_temp.act_as('a');
insert into chat select open_direct_conversation(pg_temp.u('b'));
select is((select accepted from get_inbox()), true, 'the writer needs no answer from themselves');
select is((select other_accepted from get_inbox()), false, 'and knows the other has not answered');
reset role;
select pg_temp.act_as('b');
select is_empty($$ select * from get_inbox() $$, 'an empty chat is not shown to the other');
reset role;
select pg_temp.act_as('a');
select lives_ok($$ select send_message(pg_temp.m(1), pg_temp.c(), 'hello stranger') $$, 'a message may be sent');
select throws_ok($$ select send_media_message(pg_temp.m(2), pg_temp.c(), 'image', '{}') $$, 'P0001', 'not_accepted', 'but no photo');
select throws_ok($$ insert into storage.objects (bucket_id, name) values ('chat-media', pg_temp.c() || '/' || pg_temp.u('a') || '/' || pg_temp.m(2) || '/photo') $$,
  '42501', null, 'not even an upload');
select throws_ok($$ select start_call(gen_random_uuid(), pg_temp.u('b'), false, 'phone-a-1') $$, 'P0001', 'not_accepted', 'and no call');
select lives_ok($$ select send_message(pg_temp.m(10 + n), pg_temp.c(), 'again') from generate_series(1, 4) n $$, 'a few more words');
select throws_ok($$ select send_message(pg_temp.m(20), pg_temp.c(), 'and again') $$, 'P0001', 'not_accepted', 'but not without end');
reset role;
select is((select count(*)::int from private.push_outbox where recipient_id = pg_temp.u('b')), 1, 'the request is announced once');
select is((select payload ->> 'request' from private.push_outbox where recipient_id = pg_temp.u('b')), 'true', 'as a request');
select is((select payload ->> 'preview' from private.push_outbox where recipient_id = pg_temp.u('b')), '', 'without its words');
select is((select payload ->> 'senderAvatar' from private.push_outbox where recipient_id = pg_temp.u('b')), pg_temp.u('a') || '/face.webp', 'with the sender''s picture');

-- The other looks, unseen ---------------------------------------------------------------------------
select pg_temp.act_as('b');
select is((select accepted from get_inbox()), false, 'it waits as a request');
select mark_delivered(pg_temp.c(), 5);
select mark_read(pg_temp.c(), 5);
select touch_last_seen();
select is((select unread_count from get_inbox()), 0, 'reading it counts for the reader');
select throws_ok($$ select send_message(pg_temp.m(30), pg_temp.c(), 'hm') $$, 'P0001', 'not_accepted', 'answering needs accepting');
select throws_ok($$ select set_reaction(pg_temp.m(1), '👍') $$, 'P0001', 'not_accepted', 'so does reacting');
select is(private.may_send('conversation:' || pg_temp.c(), 'broadcast'), false, 'typing is not shown');
reset role;
select pg_temp.act_as('a');
select results_eq($$ select other_delivered_seq, other_read_seq from get_inbox() $$, $$ values (0::bigint, 0::bigint) $$, 'the sender sees no receipt');
select is(get_last_seen(pg_temp.u('b')), null, 'or last seen');
select is(private.may_receive('presence:' || pg_temp.u('b'), 'presence'), false, 'or online');
select is(private.may_send('conversation:' || pg_temp.c(), 'broadcast'), false, 'and cannot show typing');
select throws_ok($$ select decline_request(pg_temp.c()) $$, 'P0001', 'not_found', 'the sender cannot decline it');
reset role;
select pg_temp.act_as('c');
select throws_ok($$ select accept_request(pg_temp.c()) $$, 'P0001', 'not_found', 'an outsider cannot accept');
select throws_ok($$ select decline_request(pg_temp.c()) $$, 'P0001', 'not_found', 'or decline');
select throws_ok($$ select set_nickname(pg_temp.c(), 'x') $$, 'P0001', 'not_found', 'or name');
reset role;

-- Declined -----------------------------------------------------------------------------------------
select pg_temp.act_as('b');
select lives_ok($$ select decline_request(pg_temp.c()) $$, 'it is declined');
select is_empty($$ select * from get_inbox() $$, 'and gone');
reset role;
select pg_temp.act_as('a');
select is((select other_accepted from get_inbox()), false, 'the sender cannot tell');
reset role;
select pg_temp.act_as('b');
select is(open_direct_conversation(pg_temp.u('a')), pg_temp.c(), 'opening the chat oneself');
select is((select accepted from get_inbox()), false, 'brings the request back');

-- Accepted -----------------------------------------------------------------------------------------
select lives_ok($$ select accept_request(pg_temp.c()) $$, 'it is accepted');
select is((select accepted from get_inbox()), true, 'and is a chat');
select lives_ok($$ select send_message(pg_temp.m(31), pg_temp.c(), 'hello') $$, 'answering works');
select throws_ok($$ select decline_request(pg_temp.c()) $$, 'P0001', 'not_found', 'a chat cannot be declined');
reset role;
select pg_temp.act_as('a');
select is((select other_accepted from get_inbox()), true, 'the sender sees it was accepted');
select lives_ok($$ select send_message(pg_temp.m(32), pg_temp.c(), 'no more limit') $$, 'the limit is gone');
select isnt(get_last_seen(pg_temp.u('b')), null, 'last seen is shown');
select is(private.may_send('conversation:' || pg_temp.c(), 'broadcast'), true, 'typing works');
select lives_ok($$ select start_call('60000000-0000-0000-0000-000000000001', pg_temp.u('b'), false, 'phone-a-1') $$, 'calls work');
select end_call('60000000-0000-0000-0000-000000000001');
reset role;

-- HD -----------------------------------------------------------------------------------------------
reset role;
insert into storage.objects (bucket_id, name, metadata) select 'chat-media', pg_temp.c() || '/' || pg_temp.u('a') || '/' || pg_temp.m(60 + n) || '/photo',
  jsonb_build_object('mimetype', 'image/jpeg', 'size', 1000) from generate_series(1, 2) n;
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
select is((select count(*)::int from private.push_outbox where kind not in ('message', 'call', 'call_over', 'read', 'unsent')), 0, 'renaming notifies nobody');
select pg_temp.act_as('b');
select set_nickname(pg_temp.c(), '   ');
select is((select nickname from get_inbox()), null, 'an empty name removes it');
reset role;

-- Both opened before anything was said ---------------------------------------------------------------
delete from chat;
select pg_temp.act_as('a');
insert into chat select open_direct_conversation(pg_temp.u('c'));
reset role;
select pg_temp.act_as('c');
select open_direct_conversation(pg_temp.u('a'));
select is((select accepted from get_inbox()), true, 'choosing to write counts as accepting');
reset role;

select * from finish();
rollback;
