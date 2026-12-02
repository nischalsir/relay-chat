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
  ('00000000-0000-0000-0000-00000000000a', 'ca@example.com', now()),
  ('00000000-0000-0000-0000-00000000000b', 'cb@example.com', now()),
  ('00000000-0000-0000-0000-00000000000c', 'cc@example.com', now());
update profiles set username = 'cal_' || right(id::text, 1), display_name = 'User ' || right(id::text, 1)
  where id::text ~ '^00000000-0000-0000-0000-00000000000[abc]$';
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object(
    'sub', '00000000-0000-0000-0000-00000000000' || who, 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-00000000000' || who)::uuid $$;
create function pg_temp.k(n int) returns uuid language sql immutable as $$ select ('40000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
grant execute on function pg_temp.act_as(text), pg_temp.u(text), pg_temp.k(int) to public;
create function pg_temp.state(n int) returns text language sql stable security definer as
  $$ select state || coalesce(':' || outcome, '') from private.calls where id = pg_temp.k(n) $$;
grant execute on function pg_temp.state(int) to public;

select pg_temp.act_as('b');
select register_device('device-b-0001', 'Phone', '1.0', true);
reset role;

-- Access -------------------------------------------------------------------------------------------
set local role anon;
select throws_ok($$ select start_call(pg_temp.k(1), pg_temp.u('b'), false, 'phone-a-1') $$, '42501', null, 'anon cannot call');
reset role;
select pg_temp.act_as('a');
select throws_ok($$ select * from private.calls $$, '42501', null, 'calls cannot be read directly');
select throws_ok($$ select * from private.call_signals $$, '42501', null, 'nor connection details');
select throws_ok($$ select private.expire_calls() $$, '42501', null, 'users cannot expire calls');
select throws_ok($$ select start_call(pg_temp.k(1), pg_temp.u('a'), false, 'phone-a-1') $$, 'P0001', 'invalid_user', 'not yourself');
select throws_ok($$ select start_call(pg_temp.k(1), pg_temp.u('b'), false, 'x') $$, 'P0001', 'invalid_call', 'a device is needed');

-- Answered call ------------------------------------------------------------------------------------
select is((select state from start_call(pg_temp.k(1), pg_temp.u('b'), true, 'phone-a-1')), 'ringing', 'a call rings');
select is((select peer_display_name from start_call(pg_temp.k(1), pg_temp.u('b'), true, 'phone-a-1')), 'User b', 'a retry returns it');
select throws_ok($$ select start_call(pg_temp.k(2), pg_temp.u('c'), false, 'phone-a-1') $$, 'P0001', 'in_call', 'one call at a time');
select throws_ok($$ select accept_call(pg_temp.k(1), 'phone-a-1') $$, 'P0001', 'not_allowed', 'a caller cannot answer');
select lives_ok($$ select send_signal(pg_temp.k(1), 'offer', 'sdp') $$, 'the caller sends an offer');
select throws_ok($$ select send_signal(pg_temp.k(1), 'virus', 'x') $$, 'P0001', 'invalid_call', 'only known signals');
select throws_ok($$ select send_signal(pg_temp.k(1), 'offer', repeat('x', 60001)) $$, 'P0001', 'invalid_call', 'of a limited size');
reset role;
select is((select kind || ':' || (payload ->> 'callerName') || ':' || (payload ->> 'video') from private.push_outbox where recipient_id = pg_temp.u('b') and kind = 'call'),
  'call:User a:true', 'a push rings the other phone');

select pg_temp.act_as('c');
select throws_ok($$ select accept_call(pg_temp.k(1), 'phone-c-1') $$, 'P0001', 'not_found', 'an outsider cannot answer');
select throws_ok($$ select end_call(pg_temp.k(1)) $$, 'P0001', 'not_found', 'or hang up');
select throws_ok($$ select send_signal(pg_temp.k(1), 'offer', 'x') $$, 'P0001', 'not_found', 'or signal');
select throws_ok($$ select * from get_signals(pg_temp.k(1), 0) $$, 'P0001', 'not_found', 'or read signals');
select is_empty($$ select * from get_call(pg_temp.k(1)) $$, 'or see it');
select is((select state || ':' || outcome from start_call(pg_temp.k(3), pg_temp.u('b'), false, 'phone-c-1')), 'ended:busy', 'someone being called is busy');
reset role;

select pg_temp.act_as('b');
select is((select id from get_live_call()), pg_temp.k(1), 'the callee sees it ringing');
select is_empty($$ select * from get_signals(pg_temp.k(1), 0) $$, 'but no addresses before answering');
select throws_ok($$ select send_signal(pg_temp.k(1), 'answer', 'x') $$, 'P0001', 'not_allowed', 'and cannot signal');
select is((select state from accept_call(pg_temp.k(1), 'phone-b-1')), 'accepted', 'answered');
select is((select callee_device from accept_call(pg_temp.k(1), 'phone-b-1')), 'phone-b-1', 'a retry is fine');
select throws_ok($$ select accept_call(pg_temp.k(1), 'tablet-b-1') $$, 'P0001', 'call_over', 'the second device is too late');
select is((select kind || payload from get_signals(pg_temp.k(1), 0)), 'offersdp', 'now the offer is there');
select lives_ok($$ select send_signal(pg_temp.k(1), 'answer', 'reply') $$, 'the callee answers');
reset role;
select is((select payload ->> 'outcome' from private.push_outbox where dedupe_key = 'call_over:' || pg_temp.k(1)), 'answered', 'other devices stop ringing');

select pg_temp.act_as('a');
select is((select payload from get_signals(pg_temp.k(1), 0)), 'reply', 'the caller gets only the other side');
select is((select state from call_alive(pg_temp.k(1))), 'accepted', 'still going');
select is((select outcome from end_call(pg_temp.k(1))), 'completed', 'hung up');
select is((select outcome from end_call(pg_temp.k(1), true)), 'completed', 'hanging up twice changes nothing');
select throws_ok($$ select send_signal(pg_temp.k(1), 'offer', 'x') $$, 'P0001', 'call_over', 'no signals after');
reset role;
select is((select count(*)::int from private.call_signals where call_id = pg_temp.k(1)), 0, 'addresses are removed');

-- Other endings ------------------------------------------------------------------------------------
select pg_temp.act_as('a');
select start_call(pg_temp.k(4), pg_temp.u('b'), false, 'phone-a-1');
select end_call(pg_temp.k(4));
select is(pg_temp.state(4), 'ended:cancelled', 'cancelled by the caller');
select start_call(pg_temp.k(5), pg_temp.u('b'), false, 'phone-a-1');
reset role;
select pg_temp.act_as('b');
select end_call(pg_temp.k(5));
select is(pg_temp.state(5), 'ended:declined', 'declined by the callee');
reset role;
select pg_temp.act_as('a');
select start_call(pg_temp.k(6), pg_temp.u('b'), false, 'phone-a-1');
reset role;
-- Both call at once.
select pg_temp.act_as('b');
select is((select id from start_call(pg_temp.k(7), pg_temp.u('a'), true, 'phone-b-1')), pg_temp.k(6), 'calling back joins the ringing call');
reset role;
update private.calls set expires_at = now() - interval '1 second' where id = pg_temp.k(6);
select pg_temp.act_as('b');
select throws_ok($$ select accept_call(pg_temp.k(6), 'phone-b-1') $$, 'P0001', 'call_over', 'too late to answer');
reset role;
select private.expire_calls();
select is(pg_temp.state(6), 'ended:missed', 'nobody answered');
select pg_temp.act_as('a');
select start_call(pg_temp.k(8), pg_temp.u('b'), false, 'phone-a-1');
reset role;
select pg_temp.act_as('b');
select accept_call(pg_temp.k(8), 'phone-b-1');
reset role;
update private.calls set expires_at = now() - interval '1 second' where id = pg_temp.k(8);
select private.expire_calls();
select is(pg_temp.state(8), 'ended:failed', 'both phones vanished, so nobody stays busy');

-- History ------------------------------------------------------------------------------------------
select pg_temp.act_as('b');
select is((select count(*)::int from get_calls(100)), 6, 'both people have their history, with missed and busy ones');
reset role;
select pg_temp.act_as('c');
select is((select count(*)::int from get_calls(100)), 1, 'nobody else''s');
reset role;

-- Blocking -----------------------------------------------------------------------------------------
select pg_temp.act_as('a');
select start_call(pg_temp.k(9), pg_temp.u('b'), false, 'phone-a-1');
reset role;
select pg_temp.act_as('b');
select block_user(pg_temp.u('a'));
select is(pg_temp.state(9), 'ended:declined', 'blocking ends the call');
reset role;
select pg_temp.act_as('a');
select throws_ok($$ select start_call(pg_temp.k(10), pg_temp.u('b'), false, 'phone-a-1') $$, 'P0001', 'blocked', 'and they cannot call again');
reset role;

select * from finish();
rollback;
