begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;

select no_plan();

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

insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-00000000000a', 'ha@example.com', now()),
  ('00000000-0000-0000-0000-00000000000b', 'hb@example.com', now()),
  ('00000000-0000-0000-0000-00000000000c', 'hc@example.com', now());
update profiles set username = 'hst_' || right(id::text, 1), display_name = 'User ' || right(id::text, 1)
  where id::text ~ '^00000000-0000-0000-0000-00000000000[abc]$';
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object(
    'sub', '00000000-0000-0000-0000-00000000000' || who, 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-00000000000' || who)::uuid $$;
create function pg_temp.k(n int) returns uuid language sql immutable as $$ select ('41000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
grant execute on function pg_temp.act_as(text), pg_temp.u(text), pg_temp.k(int) to public;
create function pg_temp.state(n int) returns text language sql stable security definer as
  $$ select state || coalesce(':' || outcome, '') from private.calls where id = pg_temp.k(n) $$;

-- Three finished calls between a and b, one between a and c.
select pg_temp.act_as('a');
select open_direct_conversation(pg_temp.u('b'));
select start_call(pg_temp.k(1), pg_temp.u('b'), false, 'phone-a-1');
select end_call(pg_temp.k(1));
select start_call(pg_temp.k(2), pg_temp.u('b'), true, 'phone-a-1');
select end_call(pg_temp.k(2));
select start_call(pg_temp.k(3), pg_temp.u('b'), false, 'phone-a-1');
select end_call(pg_temp.k(3));
select open_direct_conversation(pg_temp.u('c'));
select start_call(pg_temp.k(4), pg_temp.u('c'), false, 'phone-a-1');
select end_call(pg_temp.k(4));
select is((select count(*)::int from get_calls(100)), 4, 'a has four calls');

select is(delete_calls(array[pg_temp.k(1)]), 1, 'one call is removed');
select is((select count(*)::int from get_calls(100)), 3, 'a sees three');
select is((select count(*)::int from get_calls(100) where id = pg_temp.k(1)), 0, 'not that one');
select is(delete_calls(array[pg_temp.k(1)]), 0, 'removing it again does nothing');
select is(delete_calls(array[pg_temp.k(2), pg_temp.k(3)]), 2, 'several at once');
select is((select count(*)::int from get_calls(100)), 1, 'one left');
select is((select count(*)::int from sync_messages(open_direct_conversation(pg_temp.u('b')), 0) where type = 'call'), 3,
  'the call entries in the chat stay');
reset role;

select pg_temp.act_as('b');
select is((select count(*)::int from get_calls(100)), 3, 'b still has all of theirs');
select is(delete_calls(array[pg_temp.k(4)]), 0, 'b cannot remove a call that is not theirs');
reset role;

select pg_temp.act_as('c');
select is((select count(*)::int from get_calls(100)), 1, 'c keeps theirs');
reset role;

-- A call going on is not removed by clearing everything.
select pg_temp.act_as('a');
select start_call(pg_temp.k(5), pg_temp.u('b'), false, 'phone-a-1');
select is(delete_calls(), 1, 'clearing all removes the rest');
select is((select count(*)::int from get_calls(100)), 0, 'nothing left');
reset role;
select is((select count(*)::int from private.hidden_calls where call_id = pg_temp.k(5)), 0, 'not the ringing call');
select pg_temp.act_as('a');
select end_call(pg_temp.k(5));
select is((select count(*)::int from get_calls(100)), 1, 'it shows once it has ended');
select throws_ok($$ select delete_calls(array(select gen_random_uuid() from generate_series(1, 501))) $$, 'P0001', 'invalid_input', 'not too many at once');
reset role;

set local role anon;
select throws_ok($$ select delete_calls() $$, '42501', null, 'anon cannot');
reset role;

-- A call entry in the chat cannot be deleted for everyone, not even by the one who called.
select pg_temp.act_as('a');
select throws_ok(format('select unsend_message(%L)', (select id from sync_messages(open_direct_conversation(pg_temp.u('b')), 0) where type = 'call' limit 1)),
  'P0001', 'not_allowed', 'the caller cannot unsend a call');
select lives_ok(format('select hide_message(%L)', (select id from sync_messages(open_direct_conversation(pg_temp.u('b')), 0) where type = 'call' limit 1)),
  'but can remove it for themselves');
reset role;

select * from finish();
rollback;
