begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;

select no_plan();

-- Fixtures -----------------------------------------------------------------------------------------
insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-00000000000a', 'a@example.com', now()),
  ('00000000-0000-0000-0000-00000000000b', 'b@example.com', now()),
  ('00000000-0000-0000-0000-00000000000c', 'c@example.com', now()),
  ('00000000-0000-0000-0000-00000000000d', 'unconfirmed@example.com', null);

create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object(
    'sub', '00000000-0000-0000-0000-00000000000' || who, 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
grant execute on function pg_temp.act_as(text) to public;

-- New accounts -------------------------------------------------------------------------------------
select is((select count(*)::int from profiles where id::text like '00000000-0000-0000-0000-00000000000_'), 4, 'a profile is created for each new user');
select is((select count(*)::int from user_settings where user_id::text like '00000000-0000-0000-0000-00000000000_'), 4, 'settings are created for each new user');

-- Structure ----------------------------------------------------------------------------------------
select is_empty(
  $$ select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace
     where n.nspname in ('public', 'private') and c.relkind = 'r' and not c.relrowsecurity $$,
  'RLS is on for every table');
select is_empty(
  $$ select p.proname from pg_proc p join pg_namespace n on n.oid = p.pronamespace
     where n.nspname in ('public', 'private') and has_function_privilege('anon', p.oid, 'execute') $$,
  'anon can execute nothing');
select is_empty(
  $$ select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace
     where n.nspname in ('public', 'private') and c.relkind = 'r'
       and has_table_privilege('anon', c.oid, 'select, insert, update, delete') $$,
  'anon can touch no table');
select is_empty(
  $$ select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace
     where n.nspname in ('public', 'private') and c.relkind = 'r'
       and has_table_privilege('authenticated', c.oid, 'insert, update, delete, truncate') $$,
  'signed-in users write only through functions');
select is_empty(
  $$ select p.proname from pg_proc p join pg_namespace n on n.oid = p.pronamespace
     where n.nspname = 'public' and p.prosecdef $$,
  'no definer function is exposed');
select is_empty(
  $$ select p.proname from pg_proc p join pg_namespace n on n.oid = p.pronamespace
     where n.nspname in ('public', 'private')
       and not coalesce(p.proconfig @> array['search_path=""'], false) $$,
  'every function pins its search_path');

-- Usernames ----------------------------------------------------------------------------------------
select pg_temp.act_as('a');
select lives_ok($$ select claim_username('Asha_1') $$, 'a can claim a username');
select is((select username from profiles), 'asha_1', 'the username is stored in lowercase');
select throws_ok($$ select claim_username('a b') $$, 'P0001', 'invalid_username', 'spaces are rejected');
select throws_ok($$ select claim_username('ab') $$, 'P0001', 'invalid_username', 'too short is rejected');
select throws_ok($$ select claim_username(null) $$, 'P0001', 'invalid_username', 'null is rejected');
reset role;
select pg_temp.act_as('b');
select throws_ok($$ select claim_username('ASHA_1') $$, 'P0001', 'username_taken', 'case variants collide');
select lives_ok($$ select claim_username('ashax1') $$, 'b claims a name one character different');
select throws_ok($$ update profiles set username = 'zzz' $$, '42501', null, 'direct update is denied');
select throws_ok(
  $$ insert into profiles (id) values ('00000000-0000-0000-0000-0000000000ff') $$, '42501', null,
  'direct insert is denied');
select is((select count(*)::int from profiles), 1, 'b reads only their own profile row');
select is((select count(*)::int from user_settings), 1, 'b reads only their own settings');

-- Unconfirmed accounts -----------------------------------------------------------------------------
reset role;
select pg_temp.act_as('d');
select throws_ok($$ select claim_username('dddd') $$, 'P0001', 'email_not_verified', 'unconfirmed cannot claim');
select throws_ok($$ select * from search_users('ash') $$, 'P0001', 'email_not_verified', 'unconfirmed cannot search');
select throws_ok($$ select * from get_profile('00000000-0000-0000-0000-00000000000a') $$, 'P0001',
  'email_not_verified', 'unconfirmed cannot view profiles');
select throws_ok($$ select block_user('00000000-0000-0000-0000-00000000000a') $$, 'P0001',
  'email_not_verified', 'unconfirmed cannot block');
select throws_ok($$ select update_profile('x', '') $$, 'P0001', 'email_not_verified', 'unconfirmed cannot edit');
select throws_ok($$ select update_settings(true, true, true, true, true) $$, 'P0001',
  'email_not_verified', 'unconfirmed cannot change settings');

-- No session ---------------------------------------------------------------------------------------
reset role;
select set_config('request.jwt.claims', '', true);
set local role authenticated;
select throws_ok($$ select claim_username('nobody') $$, 'P0001', 'not_signed_in', 'no user means refused');
reset role;
set local role anon;
select throws_ok($$ select claim_username('nobody') $$, '42501', null, 'anon cannot call functions');
select throws_ok($$ select * from profiles $$, '42501', null, 'anon cannot read profiles');

-- Profile ------------------------------------------------------------------------------------------
reset role;
select pg_temp.act_as('a');
select lives_ok($$ select update_profile('  Asha R.  ', 'Hi') $$, 'a can edit their profile');
select is((select display_name from profiles), 'Asha R.', 'the display name is trimmed');
select throws_ok($$ select update_profile('   ', '') $$, 'P0001', 'invalid_display_name', 'blank name is rejected');
select throws_ok($$ select update_profile(repeat('x', 51), '') $$, 'P0001', 'invalid_display_name', 'long name is rejected');
select throws_ok($$ select update_profile('x', repeat('x', 161)) $$, 'P0001', 'invalid_bio', 'long bio is rejected');
select throws_ok(
  $$ select set_avatar('00000000-0000-0000-0000-00000000000b/x.webp') $$, 'P0001', 'invalid_path',
  'someone else''s folder is rejected');
select throws_ok(
  $$ select set_avatar('00000000-0000-0000-0000-00000000000a/missing.webp') $$, 'P0001', 'invalid_path',
  'a file that does not exist is rejected');
select lives_ok($$ select set_avatar(null) $$, 'the photo can be removed');

-- Search -------------------------------------------------------------------------------------------
select results_eq(
  $$ select username from search_users('ASH') order by 1 $$, $$ values ('ashax1') $$,
  'search ignores case and leaves out yourself');
select throws_ok($$ select * from search_users('as') $$, 'P0001', 'invalid_prefix', 'short prefix is rejected');
select is_empty($$ select * from search_users('%%%') $$, 'percent is not a wildcard');
reset role;
select pg_temp.act_as('c');
select results_eq(
  $$ select username from search_users('asha_') $$, $$ values ('asha_1') $$, 'underscore is not a wildcard');
select is((select username from get_profile('00000000-0000-0000-0000-00000000000a')), 'asha_1', 'a profile can be viewed');
select is_empty($$ select * from get_profile('00000000-0000-0000-0000-00000000000d') $$,
  'an account without a username is not visible');

-- Blocking -----------------------------------------------------------------------------------------
select lives_ok($$ select block_user('00000000-0000-0000-0000-00000000000a') $$, 'c blocks a');
select lives_ok($$ select block_user('00000000-0000-0000-0000-00000000000a') $$, 'blocking twice is fine');
select throws_ok($$ select block_user('00000000-0000-0000-0000-00000000000c') $$, 'P0001', 'invalid_user', 'cannot block yourself');
select throws_ok($$ select block_user('00000000-0000-0000-0000-0000000000ff') $$, 'P0001', 'not_found', 'cannot block nobody');
select is_empty($$ select * from search_users('asha_') $$, 'the blocker no longer finds the blocked');
select results_eq($$ select username from get_blocked() $$, $$ values ('asha_1') $$, 'the block list shows who');
reset role;
select pg_temp.act_as('a');
select is_empty($$ select * from get_profile('00000000-0000-0000-0000-00000000000c') $$, 'the blocked cannot view the blocker');
select is_empty($$ select * from blocks $$, 'the blocked cannot see the block');
reset role;
select pg_temp.act_as('c');
select lives_ok($$ select unblock_user('00000000-0000-0000-0000-00000000000a') $$, 'c unblocks a');
select isnt_empty($$ select * from search_users('asha_') $$, 'search works again');

-- Reports ------------------------------------------------------------------------------------------
select lives_ok($$ select report_user('00000000-0000-0000-0000-00000000000a', 'spam') $$, 'a report can be made');
select throws_ok($$ select report_user('00000000-0000-0000-0000-00000000000a', '  ') $$, 'P0001', 'invalid_reason', 'empty reason is rejected');
select throws_ok($$ select * from private.reports $$, '42501', null, 'reports cannot be read');

-- Settings -----------------------------------------------------------------------------------------
select lives_ok($$ select update_settings(false, true, false, true, false) $$, 'settings can change');
select results_eq(
  $$ select notify_messages, notify_calls, show_preview, share_last_seen, share_read_receipts from user_settings $$,
  $$ values (false, true, false, true, false) $$, 'settings are stored');
select throws_ok($$ select update_settings(null, true, true, true, true) $$, 'P0001', 'invalid_settings', 'null is rejected');

-- Rate limits --------------------------------------------------------------------------------------
reset role;
select pg_temp.act_as('b');
do $$ begin for i in 1..30 loop perform * from search_users('zzz'); end loop; end $$;
select throws_ok($$ select * from search_users('zzz') $$, 'P0001', 'rate_limited', 'the 31st search is refused');
select lives_ok(format($$ select claim_username('name%s') $$, 2), 'claim 2 of 5');
select lives_ok(format($$ select claim_username('name%s') $$, 3), 'claim 3 of 5');
select lives_ok(format($$ select claim_username('name%s') $$, 4), 'claim 4 of 5');
select lives_ok(format($$ select claim_username('name%s') $$, 5), 'claim 5 of 5');
select throws_ok($$ select claim_username('name6') $$, 'P0001', 'rate_limited', 'the sixth claim is refused');

-- Storage ------------------------------------------------------------------------------------------
select lives_ok(
  $$ insert into storage.objects (bucket_id, name, owner_id) values
     ('avatars', '00000000-0000-0000-0000-00000000000b/one.webp', '00000000-0000-0000-0000-00000000000b') $$,
  'own avatar folder is writable');
select lives_ok($$ select set_avatar('00000000-0000-0000-0000-00000000000b/one.webp') $$, 'an uploaded photo can be set');
select throws_ok(
  $$ insert into storage.objects (bucket_id, name) values ('avatars', '00000000-0000-0000-0000-00000000000a/two.webp') $$,
  '42501', null, 'another user''s folder is not writable');
reset role;
select pg_temp.act_as('c');
select is((select count(*)::int from storage.objects where bucket_id = 'avatars' and name like '00000000-%'), 1, 'a current photo is readable by others');
reset role;
select is((select public from storage.buckets where id = 'avatars'), false, 'the bucket is private');

-- Deletion -----------------------------------------------------------------------------------------
delete from auth.users where id = '00000000-0000-0000-0000-00000000000c';
select is_empty($$ select * from profiles where id = '00000000-0000-0000-0000-00000000000c' $$, 'the profile goes with the user');

select * from finish();
rollback;
