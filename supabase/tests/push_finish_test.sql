begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;

select plan(9);

-- How the Worker finishes a push (relay_v74): the public wrapper runs as the caller, the private function checks the
-- signature.
select is((select prosecdef from pg_proc where oid = 'public.worker_finish_push(bigint, text[], text)'::regprocedure),
  false, 'the public wrapper runs as the caller');
select ok(has_function_privilege('anon', 'public.worker_finish_push(bigint, text[], text)', 'execute'),
  'the Worker (publishable key) may call it');
select ok(not has_function_privilege('authenticated', 'public.worker_finish_push(bigint, text[], text)', 'execute'),
  'signed-in users may not');

create temp table t_proof as select encode(extensions.hmac('-1:', private.worker_key(), 'sha256'), 'hex') as p;
grant select on t_proof to anon;

set local role anon;
select throws_ok($$ select worker_finish_push(-1, '{}', 'not-a-signature') $$, 'P0001', 'not_allowed',
  'a call without the Worker''s signature is refused');
select throws_ok($$ select worker_finish_push(-1, '{}', null) $$, 'P0001', 'not_allowed', 'and without any');
select lives_ok($$ select worker_finish_push(-1, '{}', (select p from t_proof)) $$, 'a signed call goes through');
select throws_ok($$ select private.group_call_max() $$, '42501', null, 'anon may run nothing else in private');
select throws_ok($$ select count(*) from private.push_outbox $$, '42501', null, 'or read anything there');
reset role;

select ok((select proconfig is not null from pg_proc where oid = 'private.group_call_max()'::regprocedure),
  'the call-limit constants have a fixed search_path');

select * from finish();
rollback;
