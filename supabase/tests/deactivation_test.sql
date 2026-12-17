begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;

select no_plan();

-- Fixtures -----------------------------------------------------------------------------------------
insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-0000000000d1', 'd1@example.com', now()),
  ('00000000-0000-0000-0000-0000000000d2', 'd2@example.com', now()),
  ('00000000-0000-0000-0000-0000000000d3', 'd3@example.com', now());

create function pg_temp.u(who text) returns uuid language sql as $$
  select ('00000000-0000-0000-0000-0000000000d' || who)::uuid $$;

create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('role', 'postgres', true);
  perform set_config('request.jwt.claims', json_build_object(
    'sub', pg_temp.u(who), 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;

-- Signed in with an amr entry of [method] made [age] seconds ago.
create function pg_temp.act_with_amr(who text, method text, age int) returns void language plpgsql as $$
begin
  perform set_config('role', 'postgres', true);
  perform set_config('request.jwt.claims', json_build_object(
    'sub', pg_temp.u(who), 'role', 'authenticated',
    'amr', json_build_array(json_build_object('method', method,
      'timestamp', extract(epoch from now())::bigint - age)))::text, true);
  execute 'set local role authenticated';
end $$;

create function pg_temp.as_admin() returns void language plpgsql as $$
begin
  execute 'reset role';
  perform set_config('request.jwt.claims', '', true);
end $$;
grant execute on all functions in schema pg_temp to public;

select set_config('relay.badge', 'on', true);
update public.profiles set username = 'deact_one', display_name = 'Asha Rai', bio = 'hello',
  avatar_path = pg_temp.u('1') || '/a.jpg', cover_path = pg_temp.u('1') || '/c.jpg',
  social_links = '[{"kind":"instagram","value":"asha"}]'::jsonb, name_style = 'gold',
  card_public = true, verified_at = now() - interval '2 days', verified_until = now() + interval '20 days'
  where id = pg_temp.u('1');
update public.profiles set username = 'deact_two', display_name = 'Bina' where id = pg_temp.u('2');
update public.profiles set username = 'deact_three', display_name = 'Chet' where id = pg_temp.u('3');
select set_config('relay.badge', '', true);
insert into private.friends (a, b) values (least(pg_temp.u('1'), pg_temp.u('2')), greatest(pg_temp.u('1'), pg_temp.u('2')));
insert into private.devices (fid, user_id) values ('fid-for-d1-phone', pg_temp.u('1'));
insert into private.last_seen (user_id, at, online_until) values (pg_temp.u('1'), now(), now() + interval '2 minutes');

create temp table original as select * from public.profiles where id = pg_temp.u('1');
grant select on original to public;

-- Deactivating -------------------------------------------------------------------------------------
select lives_ok($$ select private.deactivate(pg_temp.u('1')) $$, 'the server can deactivate an account');

select results_eq(
  $$ select display_name, avatar_path, bio, cover_path, social_links, profile_song, name_style, verified_at, verified_until, card_public
       from public.profiles where id = pg_temp.u('1') $$,
  $$ values ('deact_one'::text, 'relay:deactivated'::text, ''::text, null::text, '[]'::jsonb, null::jsonb, null::text, null::timestamptz, null::timestamptz, false) $$,
  'deactivate masks the profile');
select is((select username from public.profiles where id = pg_temp.u('1')), 'deact_one', 'the username stays');

select ok((select purge_at between now() + interval '15 days' - interval '1 minute' and now() + interval '15 days'
             from private.deactivations where user_id = pg_temp.u('1')), 'deactivate sets purge 15 days out');
select is((select count(*)::int from private.devices where user_id = pg_temp.u('1')), 0, 'deactivate removes push devices');
select is_empty($$ select 1 from private.last_seen where user_id = pg_temp.u('1') $$, 'deactivate clears the online status');
select isnt_empty($$ select 1 from realtime.messages where topic = 'user:' || pg_temp.u('2') and event = 'friends' $$,
  'friends are told to refresh');

create temp table first_run as select purge_at, held from private.deactivations where user_id = pg_temp.u('1');
grant select on first_run to public;
select is(private.deactivate(pg_temp.u('1')), (select purge_at from first_run), 'deactivate again keeps the date');
select is((select held ->> 'display_name' from private.deactivations where user_id = pg_temp.u('1')), 'Asha Rai',
  'deactivate is idempotent and keeps the first held copy');

-- The deactivated account ---------------------------------------------------------------------------
select pg_temp.act_as('1');
select throws_ok($$ select * from search_users('dea') $$, 'P0001', 'account_deactivated', 'a deactivated user is blocked');
select lives_ok($$ select device_check(repeat('x', 40), 'Pixel') $$, 'device_check works while deactivated');
select is((deactivation_status() ->> 'deactivated'), 'true', 'status reports it');
select is((deactivation_status() ->> 'purge_at')::timestamptz, (select purge_at from first_run), 'status gives the date');

select pg_temp.act_with_amr('1', 'password', 5);
select throws_ok($$ select reactivate() $$, 'P0001', 'requires_code', 'reactivate without a fresh code is refused');
select pg_temp.act_with_amr('1', 'webauthn', 5);
select throws_ok($$ select reactivate() $$, 'P0001', 'requires_code', 'a passkey sign-in still needs the code');
select pg_temp.act_with_amr('1', 'otp', 700);
select throws_ok($$ select reactivate() $$, 'P0001', 'requires_code', 'an old code is not enough');

select pg_temp.act_with_amr('1', 'otp', 5);
select lives_ok($$ select reactivate() $$, 'a fresh code reactivates');
select pg_temp.as_admin();
select results_eq(
  $$ select display_name, avatar_path, bio, cover_path, social_links, name_style, card_public, verified_at, verified_until
       from public.profiles where id = pg_temp.u('1') $$,
  $$ select display_name, avatar_path, bio, cover_path, social_links, name_style, card_public, verified_at, verified_until
       from original $$,
  'reactivate restores everything');
select is_empty($$ select 1 from private.deactivations where user_id = pg_temp.u('1') $$, 'no deactivation is left');
select pg_temp.act_as('1');
select lives_ok($$ select * from search_users('dea') $$, 'the account works again');
select is((deactivation_status() ->> 'deactivated'), 'false', 'status says active');

-- Purging ------------------------------------------------------------------------------------------
select pg_temp.as_admin();
select private.deactivate(pg_temp.u('1'));
select private.deactivate(pg_temp.u('3'));
update private.deactivations set purge_at = now() - interval '1 minute' where user_id = pg_temp.u('1');
select results_eq($$ select * from private.purge_due(10) $$, $$ values (pg_temp.u('1')) $$,
  'purge_due lists only accounts past their date');

-- Who may call what --------------------------------------------------------------------------------
select pg_temp.act_as('2');
select throws_ok($$ select private.deactivate(pg_temp.u('3')) $$, '42501', null, 'others cannot deactivate');
select throws_ok($$ select public.deactivate(pg_temp.u('3')) $$, '42501', null, 'the public wrapper is service-only');
select throws_ok($$ select * from public.purge_due(10) $$, '42501', null, 'others cannot list purges');


-- What everyone else can do (Task 2) ---------------------------------------------------------------
select pg_temp.as_admin();
delete from private.deactivations;   -- start clean: d1 and d3 active again (profiles are not needed here)
insert into private.phone_numbers (user_id, e164, hash, discoverable) values
  (pg_temp.u('1'), '+9779800000001', repeat('a', 64), true);
create temp table dm (id uuid);
grant all on dm to public;
select pg_temp.act_as('2');
insert into dm select open_direct_conversation(pg_temp.u('1'));
select pg_temp.as_admin();
insert into private.conversations (id, type, title) values ('00000000-0000-0000-0000-0000000000e1', 'group', 'Trip');
insert into private.conversation_members (conversation_id, user_id) values
  ('00000000-0000-0000-0000-0000000000e1', pg_temp.u('1')), ('00000000-0000-0000-0000-0000000000e1', pg_temp.u('2'));
select private.deactivate(pg_temp.u('1'));

select pg_temp.act_as('2');
select is_empty($$ select 1 from search_users('deact_o') $$, 'search hides deactivated');
select is_empty($$ select 1 from match_contacts(array[repeat('a', 64)]) $$, 'contacts hide deactivated');
select lives_ok($$ select open_direct_conversation(pg_temp.u('1')) $$, 'the chat still opens');
select lives_ok($$ select send_message(gen_random_uuid(), (select id from dm), 'hi') $$, 'a message still sends');
select lives_ok($$ select send_text(gen_random_uuid(), (select id from dm), 'hi', null, null) $$, 'a text still sends');
select pg_temp.act_as('1');
select throws_ok($$ select * from get_inbox_v2() $$, 'P0001', 'account_deactivated', 'but the deleted account cannot fetch it');
select pg_temp.act_as('2');
select throws_ok($$ select start_call(gen_random_uuid(), pg_temp.u('1'), false, 'phone-b') $$, 'P0001', 'account_deactivated',
  'no call');
select throws_ok($$ select send_star_gift_v2(pg_temp.u('1'), 'rose', 1, (select id from dm), null, gen_random_uuid()) $$,
  'P0001', 'account_deactivated', 'no gift');
select pg_temp.act_as('3');
select throws_ok($$ select add_friend(pg_temp.u('1')) $$, 'P0001', 'account_deactivated', 'no friend request');
select throws_ok($$ select claim_username('deact_one') $$, 'P0001', 'username_taken', 'the username stays reserved');
select pg_temp.as_admin();
insert into private.last_seen (user_id, at, online_until) values (pg_temp.u('1'), now(), now() + interval '2 minutes')
  on conflict (user_id) do update set online_until = excluded.online_until;
select set_config('request.jwt.claims', json_build_object('sub', pg_temp.u('2'))::text, true);
select ok(not private.can_see_presence(pg_temp.u('2'), pg_temp.u('1')), 'nobody sees a deleted account online');
select set_config('request.jwt.claims', json_build_object('sub', pg_temp.u('1'))::text, true);
select ok(not private.may_send('presence:' || pg_temp.u('1'), 'presence'), 'a deleted account cannot announce itself online');

select pg_temp.act_as('2');
select results_eq($$ select display_name, avatar_path from get_friends() where user_id = pg_temp.u('1') $$,
  $$ values ('deact_one'::text, 'relay:deactivated'::text) $$, 'friends see username only');
select results_eq($$ select other_display_name, other_avatar_path from get_inbox_v2() where conversation_id = (select id from dm) $$,
  $$ values ('deact_one'::text, 'relay:deactivated'::text) $$, 'the chat list shows the username only');

select pg_temp.act_with_amr('1', 'otp', 5);
select reactivate();
select pg_temp.act_as('2');
select lives_ok($$ select send_message(gen_random_uuid(), (select id from dm), 'welcome back') $$, 'after reactivating, messages go again');

select * from finish();
rollback;
