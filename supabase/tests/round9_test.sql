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

insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-00000000000a', 'ra@example.com', now()),
  ('00000000-0000-0000-0000-00000000000b', 'rb@example.com', now()),
  ('00000000-0000-0000-0000-00000000000c', 'rc@example.com', now());
update profiles set username = 'rnd_' || right(id::text, 1), display_name = 'User ' || right(id::text, 1)
  where id::text ~ '^00000000-0000-0000-0000-00000000000[abc]$';
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object(
    'sub', '00000000-0000-0000-0000-00000000000' || who, 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-00000000000' || who)::uuid $$;
create function pg_temp.m(n int) returns uuid language sql immutable as $$ select ('90000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
grant execute on function pg_temp.act_as(text), pg_temp.u(text), pg_temp.m(int) to public;
create temp table chat (id uuid);
grant all on chat to public;
create function pg_temp.c() returns uuid language sql stable as $$ select id from chat limit 1 $$;
grant execute on function pg_temp.c() to public;

select pg_temp.act_as('a');
insert into chat select open_direct_conversation(pg_temp.u('b'));

-- Location -------------------------------------------------------------------------------------------
select is((select media ->> 'lat' from send_location(pg_temp.m(1), pg_temp.c(), '{"lat": 27.7172, "lng": 85.324, "accuracy": 12, "address": "Kathmandu"}')),
  '27.717200', 'a location is sent');
select throws_ok($$ select send_location(pg_temp.m(2), pg_temp.c(), '{"lat": 95, "lng": 0}') $$, 'P0001', 'invalid_media', 'a place off the map is refused');
select throws_ok($$ select send_location(pg_temp.m(3), pg_temp.c(), '{"lat": "x", "lng": 0}') $$, 'P0001', 'invalid_media', 'and nonsense');

-- Link previews ---------------------------------------------------------------------------------------
select is((select preview ->> 'title' from send_text(pg_temp.m(4), pg_temp.c(), 'look https://example.com/a', null,
  '{"url": "https://example.com/a", "title": "Example", "site": "example.com", "image_path": "somewhere/else"}')), 'Example', 'a preview is kept');
select is((select preview ? 'image_path' from sync_messages(pg_temp.c(), 0) where id = pg_temp.m(4)), false, 'but not a picture that is not its own');
select is((select preview from send_text(pg_temp.m(5), pg_temp.c(), 'no link here', null, '{"url": "https://example.com/a", "title": "x"}')), null,
  'a preview for a link that is not in the words is dropped');
select is((select preview from send_text(pg_temp.m(6), pg_temp.c(), 'http://example.com', null, '{"url": "http://example.com", "title": "x"}')), null,
  'only https');

-- Message info -----------------------------------------------------------------------------------------
select is((select delivered_at from message_info(pg_temp.m(4))), null, 'not delivered yet');
reset role;
select pg_temp.act_as('b');
select mark_delivered(pg_temp.c(), 1);
select throws_ok($$ select * from message_info(pg_temp.m(4)) $$, 'P0001', 'not_allowed', 'only the sender asks');
reset role;
select pg_temp.act_as('a');
select is((select delivered_at is not null from message_info(pg_temp.m(1))), true, 'the first arrived');
select is((select delivered_at from message_info(pg_temp.m(4))), null, 'the later one not yet');
reset role;
select pg_temp.act_as('b');
select mark_read(pg_temp.c(), 100);
reset role;
select pg_temp.act_as('a');
select is((select read_at is not null and delivered_at is not null from message_info(pg_temp.m(4))), true, 'read and delivered');

-- Scheduled ----------------------------------------------------------------------------------------------
select throws_ok($$ select schedule_message(pg_temp.m(10), pg_temp.c(), 'too soon', now()) $$, 'P0001', 'invalid_time', 'not in the past');
select lives_ok($$ select schedule_message(pg_temp.m(10), pg_temp.c(), 'later', now() + interval '1 hour') $$, 'scheduled');
select lives_ok($$ select schedule_message(pg_temp.m(11), pg_temp.c(), 'cancel me', now() + interval '1 hour') $$, 'another');
select is((select count(*)::int from list_scheduled(pg_temp.c())), 2, 'both are listed');
select cancel_scheduled(pg_temp.m(11));
select is((select count(*)::int from list_scheduled(pg_temp.c())), 1, 'one is cancelled');
reset role;
select pg_temp.act_as('b');
select is((select count(*)::int from list_scheduled(pg_temp.c())), 0, 'b sees none of them');
select cancel_scheduled(pg_temp.m(10));
reset role;
select is((select count(*)::int from private.scheduled_messages where conversation_id = pg_temp.c()), 1, 'and cannot cancel them');
update private.scheduled_messages set send_at = now() - interval '1 second' where conversation_id = pg_temp.c();
select is(private.send_due(), 1, 'it goes out when due');
select is((select sender_id from private.messages where id = pg_temp.m(10)), pg_temp.u('a'), 'from a');
select is((select count(*)::int from private.scheduled_messages where conversation_id = pg_temp.c()), 0, 'and leaves the list');
-- Blocked by then: kept, marked failed.
select pg_temp.act_as('a');
select schedule_message(pg_temp.m(12), pg_temp.c(), 'never', now() + interval '1 hour');
reset role;
select pg_temp.act_as('b');
select block_user(pg_temp.u('a'));
reset role;
update private.scheduled_messages set send_at = now() - interval '1 second' where conversation_id = pg_temp.c();
select is(private.send_due(), 0, 'nothing goes to someone who blocked');
select isnt((select failed from private.scheduled_messages where id = pg_temp.m(12)), null, 'it says why');
select pg_temp.act_as('b');
select unblock_user(pg_temp.u('a'));
reset role;
insert into private.friends (a, b) values (least(pg_temp.u('a'), pg_temp.u('b')), greatest(pg_temp.u('a'), pg_temp.u('b')));

-- Clearing and deleting ------------------------------------------------------------------------------------
select pg_temp.act_as('b');
select is((select count(*)::int from sync_messages(pg_temp.c(), 0) where not hidden), 5, 'b sees everything');
select clear_chat(pg_temp.c(), false);
select is((select count(*)::int from sync_messages(pg_temp.c(), 0) where not hidden), 0, 'cleared for b');
select is((select count(*)::int from get_inbox()), 1, 'the chat stays');
select clear_chat(pg_temp.c(), true);
select is((select count(*)::int from get_inbox()), 0, 'deleted from the list');
reset role;
select pg_temp.act_as('a');
select is((select count(*)::int from sync_messages(pg_temp.c(), 0) where not hidden), 5, 'a still has everything');
select send_message(pg_temp.m(20), pg_temp.c(), 'are you there');
reset role;
select pg_temp.act_as('b');
select is((select count(*)::int from get_inbox()), 1, 'a new message brings it back');
select is((select count(*)::int from sync_messages(pg_temp.c(), 0) where not hidden), 1, 'with only the new message');
-- Deleted, then opened again from Friends: the same chat comes back, empty, and can be written in.
select clear_chat(pg_temp.c(), true);
select is((select count(*)::int from get_inbox()), 0, 'deleted again');
select is((select conversation_id from get_friends() where user_id = pg_temp.u('a')), null,
  'the friends list does not hand out the deleted chat, so the app opens it properly');
select is(open_direct_conversation(pg_temp.u('a')), pg_temp.c(), 'opening the friend gives the same chat');
select is((select count(*)::int from get_inbox()), 1, 'opening it brings it back to the list');
select is((select conversation_id from get_friends() where user_id = pg_temp.u('a')), pg_temp.c(), 'and the friends list has it again');
select is((select count(*)::int from sync_messages(pg_temp.c(), 0) where not hidden), 0, 'without the deleted messages');
select is((select count(*)::int from send_message(pg_temp.m(21), pg_temp.c(), 'hii')), 1, 'and a message can be sent');
reset role;
select pg_temp.act_as('c');
select throws_ok($$ select clear_chat(pg_temp.c(), true) $$, 'P0001', 'not_found', 'an outsider cannot');
reset role;

select * from finish();
rollback;
