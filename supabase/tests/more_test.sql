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
  ('00000000-0000-0000-0000-00000000000a', 'xa@example.com', now()),
  ('00000000-0000-0000-0000-00000000000b', 'xb@example.com', now()),
  ('00000000-0000-0000-0000-00000000000c', 'xc@example.com', now());
update profiles set username = 'mor_' || right(id::text, 1), display_name = 'User ' || right(id::text, 1)
  where id::text ~ '^00000000-0000-0000-0000-00000000000[abc]$';
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object(
    'sub', '00000000-0000-0000-0000-00000000000' || who, 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-00000000000' || who)::uuid $$;
create function pg_temp.m(n int) returns uuid language sql immutable as $$ select ('70000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
grant execute on function pg_temp.act_as(text), pg_temp.u(text), pg_temp.m(int) to public;
create temp table chat (id uuid);
grant all on chat to public;
create function pg_temp.c() returns uuid language sql stable as $$ select id from chat limit 1 $$;
create function pg_temp.p(n int) returns text language sql stable as $$ select pg_temp.c() || '/' || pg_temp.u('a') || '/' || pg_temp.m(n) || '/voice' $$;
grant execute on function pg_temp.c(), pg_temp.p(int) to public;

select pg_temp.act_as('a');
insert into chat select open_direct_conversation(pg_temp.u('b'));
reset role;

-- Voice ------------------------------------------------------------------------------------------------
insert into private.uploads (path, user_id, size, mime, done) select pg_temp.p(n), split_part(pg_temp.p(n), '/', 2)::uuid, 9000, m, true
  from (values (1, 'audio/mp4'), (2, 'audio/mp4'), (3, 'text/html')) v(n, m);
select pg_temp.act_as('a');
select is((select media -> 'waveform' from send_media_message(pg_temp.m(1), pg_temp.c(), 'voice',
  jsonb_build_object('path', pg_temp.p(1), 'waveform', jsonb_build_array(0, 20, 100, 55), 'duration_ms', 4200))), '[0, 20, 100, 55]'::jsonb, 'a voice message keeps its shape');
select is((select media ? 'waveform' from send_media_message(pg_temp.m(2), pg_temp.c(), 'voice',
  jsonb_build_object('path', pg_temp.p(2), 'waveform', jsonb_build_array(0, 500, 'x')))), false, 'a bad shape is dropped');
reset role;
insert into private.uploads (path, user_id, size, mime, done) select pg_temp.p(5), split_part(pg_temp.p(5), '/', 2)::uuid, 9000, 'audio/mp4', true;
select pg_temp.act_as('a');
select is((select (media ->> 'once')::boolean from send_media_message(pg_temp.m(5), pg_temp.c(), 'voice', jsonb_build_object('path', pg_temp.p(5), 'once', true))), true, 'a voice message can be heard once');
reset role;
select pg_temp.act_as('b');
select is((select (media ->> 'opened')::boolean from open_once(pg_temp.m(5))), true, 'b opens it');
select throws_ok($$ select open_once(pg_temp.m(5)) $$, 'P0001', 'already_opened', 'and only once');
reset role;
select pg_temp.act_as('a');
select throws_ok($$ select send_media_message(pg_temp.m(3), pg_temp.c(), 'voice', jsonb_build_object('path', pg_temp.p(3))) $$,
  'P0001', 'invalid_media', 'a page is not a voice message');
select throws_ok($$ select send_media_message(pg_temp.m(4), pg_temp.c(), 'call', '{}') $$, 'P0001', 'invalid_message', 'nobody can fake a call');

-- Search -----------------------------------------------------------------------------------------------
select send_message(pg_temp.m(10), pg_temp.c(), 'Meet at the Trail head');
select send_message(pg_temp.m(11), pg_temp.c(), '100% sure');
select send_message(pg_temp.m(12), pg_temp.c(), 'gone soon');
select unsend_message(pg_temp.m(12));
select is((select count(*)::int from search_messages(pg_temp.c(), 'trail')), 1, 'search ignores case');
select is((select count(*)::int from search_messages(pg_temp.c(), '0%')), 1, 'a percent sign is just a character');
select is((select count(*)::int from search_messages(pg_temp.c(), '%%')), 0, 'and does not match everything');
select is((select count(*)::int from search_messages(pg_temp.c(), 'gone')), 0, 'unsent messages are not found');
select throws_ok($$ select * from search_messages(pg_temp.c(), 'x') $$, 'P0001', 'invalid_text', 'at least two letters');
reset role;
select pg_temp.act_as('b');
select hide_message(pg_temp.m(10));
select is((select count(*)::int from search_messages(pg_temp.c(), 'trail')), 0, 'deleted for me is not found');
reset role;
select pg_temp.act_as('c');
select throws_ok($$ select * from search_messages(pg_temp.c(), 'trail') $$, 'P0001', 'not_found', 'an outsider cannot search');

-- Stars and pins -----------------------------------------------------------------------------------------
select throws_ok($$ select set_star(pg_temp.m(11), true) $$, 'P0001', 'not_found', 'or star');
select throws_ok($$ select pin_message(pg_temp.c(), pg_temp.m(11)) $$, 'P0001', 'not_found', 'or pin');
reset role;
select pg_temp.act_as('b');
select is((select starred from set_star(pg_temp.m(11), true)), true, 'b stars a message');
select is((select count(*)::int from get_starred()), 1, 'and finds it among starred');
reset role;
select pg_temp.act_as('a');
select is((select starred from sync_messages(pg_temp.c(), 0) where id = pg_temp.m(11)), false, 'a does not know');
select is((select count(*)::int from get_starred()), 0, 'or see it');
select lives_ok($$ select pin_message(pg_temp.c(), pg_temp.m(11)) $$, 'a pins a message');
reset role;
select pg_temp.act_as('b');
select is((select pinned_message_id from get_inbox()), pg_temp.m(11), 'both see it pinned');
select throws_ok($$ select pin_message(pg_temp.c(), pg_temp.m(12)) $$, 'P0001', 'not_found', 'an unsent message cannot be pinned');
reset role;
select pg_temp.act_as('a');
select unsend_message(pg_temp.m(11));
select is((select pinned_message_id from get_inbox()), null, 'unsending unpins it');
reset role;
select pg_temp.act_as('b');
select is((select count(*)::int from get_starred()), 0, 'and it leaves the starred list');
reset role;

-- Calls in the chat ----------------------------------------------------------------------------------------
select pg_temp.act_as('a');
select start_call(pg_temp.m(20), pg_temp.u('b'), true, 'phone-a-1');
select end_call(pg_temp.m(20));
reset role;
select is((select media ->> 'outcome' from private.messages where type = 'call' and media ->> 'call_id' = pg_temp.m(20)::text), 'cancelled', 'an unanswered call is in the chat');
select is((select media ->> 'video' from private.messages where type = 'call' and media ->> 'call_id' = pg_temp.m(20)::text), 'true', 'as a video call');
select is((select count(*)::int from private.push_outbox where payload ->> 'type' = 'call'), 0, 'with no message notification of its own');
select pg_temp.act_as('a');
select start_call(pg_temp.m(21), pg_temp.u('b'), false, 'phone-a-1');
reset role;
select pg_temp.act_as('b');
select accept_call(pg_temp.m(21), 'phone-b-1');
reset role;
update private.calls set accepted_at = now() - interval '75 seconds' where id = pg_temp.m(21);
select pg_temp.act_as('b');
select end_call(pg_temp.m(21));
select is((select (media ->> 'duration_seconds')::int from sync_messages(pg_temp.c(), 0) where type = 'call' and media ->> 'call_id' = pg_temp.m(21)::text), 75, 'a finished call says how long');
select is((select last_message ->> 'type' from get_inbox()), 'call', 'and is the newest in the list');
reset role;

select * from finish();
rollback;
