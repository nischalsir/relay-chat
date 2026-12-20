begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;
select no_plan();

insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-0000000009f1', 'fa@example.com', now()),
  ('00000000-0000-0000-0000-0000000009f2', 'fb@example.com', now()),
  ('00000000-0000-0000-0000-0000000009f3', 'fc@example.com', now());
create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-0000000009f' || who)::uuid $$;
create function pg_temp.p(who text) returns public.profiles language sql stable as $$ select p from public.profiles p where p.id = pg_temp.u(who) $$;

select is(private.grant_verified_days(pg_temp.u('1'), 7, 'ads'), now() + interval '7 days', 'ten ads give seven days');
select is((pg_temp.p('1')).verified_at, now(), 'the badge starts now');
select is((pg_temp.p('1')).verified_until, now() + interval '7 days', 'and ends in seven days');
select is(private.grant_verified_days(pg_temp.u('1'), 3, 'invite'), now() + interval '10 days', 'days add up');

select set_config('relay.badge', 'on', true);
update public.profiles set verified_at = now() - interval '40 days', verified_until = now() - interval '5 days' where id = pg_temp.u('2');
update public.profiles set verified_at = now() - interval '40 days', verified_until = null where id = pg_temp.u('3');
select set_config('relay.badge', 'off', true);
select is(private.grant_verified_days(pg_temp.u('2'), 7, 'ads'), now() + interval '7 days', 'an ended badge counts from today');
select is((pg_temp.p('2')).verified_at, now(), 'and starts again today');
select is(private.grant_verified_days(pg_temp.u('3'), 7, 'ads'), null, 'a badge without an end gets no end');
select is((pg_temp.p('3')).verified_until, null, 'and stays that way');

select throws_ok($$ select private.grant_verified_days(pg_temp.u('1'), 0, 'x') $$, 'P0001', 'invalid_input', 'no empty grants');
select throws_ok($$ select private.grant_verified_days(pg_temp.u('1'), 367, 'x') $$, 'P0001', 'invalid_input', 'a year at most');
select throws_ok($$ select private.grant_verified_days(gen_random_uuid(), 7, 'x') $$, 'P0001', 'not_found', 'only for real people');
select ok(not has_function_privilege('authenticated', 'private.grant_verified_days(uuid,int,text)', 'execute'), 'the app can''t call it');
select ok(not has_function_privilege('anon', 'private.grant_verified_days(uuid,int,text)', 'execute'), 'nor can anyone signed out');

select * from finish();
rollback;
