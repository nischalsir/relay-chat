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
  ('00000000-0000-0000-0000-00000000000a', 'da@example.com', now()),
  ('00000000-0000-0000-0000-00000000000b', 'db@example.com', now()),
  ('00000000-0000-0000-0000-00000000000c', 'dc@example.com', now());
update profiles set username = 'dis_' || right(id::text, 1), display_name = 'User ' || right(id::text, 1)
  where id::text ~ '^00000000-0000-0000-0000-00000000000[abc]$';
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object(
    'sub', '00000000-0000-0000-0000-00000000000' || who, 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-00000000000' || who)::uuid $$;
create function pg_temp.m(n int) returns uuid language sql immutable as $$ select ('80000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
grant execute on function pg_temp.act_as(text), pg_temp.u(text), pg_temp.m(int) to public;
create temp table chat (id uuid);
grant all on chat to public;
create function pg_temp.c() returns uuid language sql stable as $$ select id from chat limit 1 $$;
grant execute on function pg_temp.c() to public;

select pg_temp.act_as('a');
insert into chat select open_direct_conversation(pg_temp.u('b'));
select send_message(pg_temp.m(1), pg_temp.c(), 'stays');
select is((select expires_at from sync_messages(pg_temp.c(), 0) where id = pg_temp.m(1)), null, 'off by default');
select throws_ok($$ select set_disappearing(pg_temp.c(), 60) $$, 'P0001', 'invalid_setting', 'only the three choices');
select lives_ok($$ select set_disappearing(pg_temp.c(), 604800) $$, 'a turns on 7 days');
select is((select disappear_seconds from get_inbox()), 604800, 'the chat shows it');
select is((select text from sync_messages(pg_temp.c(), 0) where type = 'notice'), 'disappear:604800', 'the chat says so');
select set_disappearing(pg_temp.c(), 604800);
select is((select count(*)::int from sync_messages(pg_temp.c(), 0) where type = 'notice'), 1, 'setting it again says nothing');
select send_message(pg_temp.m(2), pg_temp.c(), 'goes in a week');
select ok((select expires_at between now() + interval '7 days' - interval '1 minute' and now() + interval '7 days' + interval '1 minute'
  from sync_messages(pg_temp.c(), 0) where id = pg_temp.m(2)), 'a new message expires in a week');
reset role;
select is((select count(*)::int from private.push_outbox where payload ->> 'type' = 'notice'), 0, 'no notification for the notice');

select pg_temp.act_as('b');
select is((select disappear_seconds from get_inbox()), 604800, 'b sees it too');
select lives_ok($$ select set_disappearing(pg_temp.c(), null) $$, 'b turns it off');
select send_message(pg_temp.m(3), pg_temp.c(), 'stays again');
select is((select expires_at from sync_messages(pg_temp.c(), 0) where id = pg_temp.m(3)), null, 'new messages stay');
reset role;
select pg_temp.act_as('c');
select throws_ok($$ select set_disappearing(pg_temp.c(), 86400) $$, 'P0001', 'not_found', 'an outsider cannot');
reset role;

-- Time passes.
update private.messages set expires_at = now() - interval '1 second' where id = pg_temp.m(2);
select is(private.expire_messages(), 1, 'the expired one is removed');
select pg_temp.act_as('a');
select ok((select deleted_at is not null and text is null from sync_messages(pg_temp.c(), 0) where id = pg_temp.m(2)), 'its text is gone');
select is((select text from sync_messages(pg_temp.c(), 0) where id = pg_temp.m(1)), 'stays', 'older messages stay');
reset role;
select is(private.expire_messages(), 0, 'nothing twice');

select * from finish();
rollback;
