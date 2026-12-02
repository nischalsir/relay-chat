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
  ('00000000-0000-0000-0000-00000000000a', 'pa@example.com', now()),
  ('00000000-0000-0000-0000-00000000000b', 'pb@example.com', now());
update profiles set username = 'psh_' || right(id::text, 1), display_name = 'User ' || right(id::text, 1)
  where id::text ~ '^00000000-0000-0000-0000-00000000000[ab]$';
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object(
    'sub', '00000000-0000-0000-0000-00000000000' || who, 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-00000000000' || who)::uuid $$;
create function pg_temp.m(n int) returns uuid language sql immutable as $$ select ('20000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
grant execute on function pg_temp.act_as(text), pg_temp.u(text), pg_temp.m(int) to public;
create temp table chat (id uuid);
grant all on chat to public;
create temp view waiting as select * from private.push_outbox where recipient_id in (pg_temp.u('a'), pg_temp.u('b'));

-- Access -------------------------------------------------------------------------------------------
select pg_temp.act_as('a');
select throws_ok($$ select * from claim_pushes(10) $$, '42501', null, 'users cannot take pushes');
select throws_ok($$ select finish_push(1, '{}') $$, '42501', null, 'users cannot finish pushes');
select throws_ok($$ select * from private.devices $$, '42501', null, 'devices cannot be read');
select throws_ok($$ select * from private.push_outbox $$, '42501', null, 'the outbox cannot be read');
select throws_ok($$ select register_device('short', '', '', true) $$, 'P0001', 'invalid_device', 'a device needs a real ID');
select throws_ok($$ select register_device(null, '', '', true) $$, 'P0001', 'invalid_device', 'and not null');
insert into chat select open_direct_conversation(pg_temp.u('b'));
reset role;
set local role anon;
select throws_ok($$ select register_device('device-anon-1', '', '', true) $$, '42501', null, 'anon cannot register');
reset role;

-- No device, no push -------------------------------------------------------------------------------
select pg_temp.act_as('a');
select send_message(pg_temp.m(1), (select id from chat), 'nobody to tell');
reset role;
select is((select count(*)::int from waiting), 0, 'nothing is queued for someone without a device');

-- Message ------------------------------------------------------------------------------------------
select pg_temp.act_as('b');
select lives_ok($$ select register_device('device-b-0001', 'Phone', '1.0', true) $$, 'b registers a device');
reset role;
select pg_temp.act_as('a');
select register_device('device-a-0001', 'Phone', '1.0', true);
select send_message(pg_temp.m(2), (select id from chat), 'hello b');
select send_message(pg_temp.m(2), (select id from chat), 'hello b');
reset role;
select is((select count(*)::int from waiting), 1, 'one push for one message, even when the send is retried');
select is((select recipient_id from waiting), pg_temp.u('b'), 'to the other person only');
select is((select payload ->> 'preview' from waiting), 'hello b', 'with a preview');
select is((select payload ->> 'senderName' from waiting), 'User a', 'and the sender''s name');
select is((select payload ->> 'seq' from waiting), (select seq::text from private.messages where id = pg_temp.m(2)), 'and its number');

-- Claiming -----------------------------------------------------------------------------------------
set local role service_role;
select results_eq($$ select kind, fids from claim_pushes(100) where recipient_id = pg_temp.u('b') $$,
  $$ values ('message', array['device-b-0001']) $$, 'the server takes it with the device');
select is_empty($$ select 1 from claim_pushes(100) where recipient_id = pg_temp.u('b') $$, 'and it is not handed out twice');
reset role;
update private.push_outbox set not_before = now() where done_at is null;
set local role service_role;
select isnt_empty($$ select 1 from claim_pushes(100) where recipient_id = pg_temp.u('b') $$, 'but is retried if never finished');
reset role;
select finish_push((select id from waiting where kind = 'message'), array['device-b-0001']);
select isnt((select done_at from waiting where kind = 'message'), null, 'finishing ends it');
select is((select count(*)::int from private.devices where user_id = pg_temp.u('b')), 0, 'a device that is gone is forgotten');

-- Preferences --------------------------------------------------------------------------------------
delete from waiting;
select pg_temp.act_as('b');
select register_device('device-b-0002', '', '', true);
select update_settings(true, true, false, true, true);
reset role;
select pg_temp.act_as('a');
select send_message(pg_temp.m(3), (select id from chat), 'secret text');
reset role;
select is((select payload ->> 'preview' from waiting), '', 'previews off sends no text');
delete from waiting;
select pg_temp.act_as('b');
select update_settings(false, true, true, true, true);
reset role;
select pg_temp.act_as('a');
select send_message(pg_temp.m(4), (select id from chat), 'x');
reset role;
select is((select count(*)::int from waiting), 0, 'notifications off queues nothing');
select pg_temp.act_as('b');
select update_settings(true, true, true, true, true);
select set_conversation_state((select id from chat), false, false, now() + interval '1 hour');
reset role;
select pg_temp.act_as('a');
select send_message(pg_temp.m(5), (select id from chat), 'x');
reset role;
select is((select count(*)::int from waiting), 0, 'a muted chat queues nothing');
select pg_temp.act_as('b');
select set_conversation_state((select id from chat), false, false, null);
select register_device('device-b-0002', '', '', false);
reset role;
select pg_temp.act_as('a');
select send_message(pg_temp.m(6), (select id from chat), 'x');
reset role;
set local role service_role;
select results_eq($$ select fids from claim_pushes(100) where recipient_id = pg_temp.u('b') $$, $$ values ('{}'::text[]) $$,
  'a device with notifications off is skipped');
reset role;

-- Unsend -------------------------------------------------------------------------------------------
delete from waiting;
select pg_temp.act_as('b');
select register_device('device-b-0002', '', '', true);
reset role;
select pg_temp.act_as('a');
select send_message(pg_temp.m(7), (select id from chat), 'oops');
select unsend_message(pg_temp.m(7));
reset role;
select isnt((select done_at from waiting where kind = 'message'), null, 'an unsent message is not announced');
select results_eq($$ select payload ->> 'messageId' from waiting where kind = 'unsent' and done_at is null $$,
  $$ values (pg_temp.m(7)::text) $$, 'and its notification is withdrawn');
select is((select count(*)::int from waiting where payload::text like '%oops%' and done_at is null), 0, 'no waiting push holds its text');

-- Read elsewhere -----------------------------------------------------------------------------------
delete from waiting;
select pg_temp.act_as('b');
select mark_read((select id from chat), 999);
reset role;
select is((select count(*)::int from waiting where kind = 'read'), 0, 'one device needs no read push');
select pg_temp.act_as('b');
select register_device('device-b-0003', '', '', true);
reset role;
select pg_temp.act_as('a');
select send_message(pg_temp.m(8), (select id from chat), 'x');
reset role;
select pg_temp.act_as('b');
select mark_read((select id from chat), 999);
reset role;
select is((select recipient_id from waiting where kind = 'read'), pg_temp.u('b'), 'a second device is told');

-- Shared phone, sign-out -----------------------------------------------------------------------------
select pg_temp.act_as('a');
select register_device('device-b-0003', '', '', true);
reset role;
select is((select user_id from private.devices where fid = 'device-b-0003'), pg_temp.u('a'), 'a device belongs to whoever signed in last');
select pg_temp.act_as('b');
select unregister_device('device-b-0003');
reset role;
select is((select user_id from private.devices where fid = 'device-b-0003'), pg_temp.u('a'), 'nobody can remove another''s device');
select pg_temp.act_as('a');
select unregister_device('device-b-0003');
reset role;
select is_empty($$ select 1 from private.devices where fid = 'device-b-0003' $$, 'the owner can');
select pg_temp.act_as('a');
do $$ begin for i in 10..24 loop perform register_device('device-many-' || i, '', '', true); end loop; end $$;
reset role;
select is((select count(*)::int from private.devices where user_id = pg_temp.u('a')), 10, 'at most ten devices');

-- Blocked ------------------------------------------------------------------------------------------
select is_empty(
  $$ select 1 from pg_proc p join pg_namespace n on n.oid = p.pronamespace
     where n.nspname = 'private' and p.proname in ('poke_dispatch', 'queue_message_push')
       and has_function_privilege('authenticated', p.oid, 'execute') $$, 'users cannot poke the server');
select is((select count(*)::int from cron.job where jobname in ('push-sweep', 'daily-cleanup')), 2, 'the schedules exist');

select * from finish();
rollback;
