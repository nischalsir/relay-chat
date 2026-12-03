begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;

select no_plan();

insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-0000000000d1', 'bk1@example.com', now()),
  ('00000000-0000-0000-0000-0000000000d2', 'bk2@example.com', now());
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object(
    'sub', '00000000-0000-0000-0000-0000000000d' || who, 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-0000000000d' || who)::uuid $$;
create function pg_temp.b(c text, n int) returns bytea language sql immutable as $$ select decode(repeat(c, n * 2), 'hex') $$;
grant execute on function pg_temp.act_as(text), pg_temp.u(text), pg_temp.b(text, int) to public;
-- What the chat-backup function does after it has seen the file in R2.
create function pg_temp.saved(who text, path text, size bigint) returns boolean language plpgsql as $$
declare
  ok boolean;
begin
  execute 'set local role service_role';
  ok := backup_saved(pg_temp.u(who), path, size);
  execute 'reset role';
  return ok;
end $$;
create temp table paths (name text primary key, path text);
grant all on paths to public;

-- Nothing yet -------------------------------------------------------------------------------------------------
select pg_temp.act_as('1');
select is(backup_info(), null, 'no backup: nothing to offer');
select throws_ok($$ select backup_upload(10) $$, 'not_found', 'no upload before a PIN is set');
select throws_ok($$ select backup_unlock(pg_temp.b('a', 32)) $$, 'not_found', 'nothing to unlock');
select throws_ok($$ select backup_file() $$, 'not_found', 'no file');
select throws_ok($$ select backup_set_pin(pg_temp.b('1', 15), pg_temp.b('a', 32), pg_temp.b('5', 32), pg_temp.b('7', 60), false) $$,
  'invalid_backup', 'a salt of the wrong size is refused');
select throws_ok($$ select backup_set_pin(pg_temp.b('1', 16), pg_temp.b('a', 32), pg_temp.b('5', 32), pg_temp.b('7', 20), false) $$,
  'invalid_backup', 'a wrapped key of the wrong size is refused');

-- PIN and first backup ----------------------------------------------------------------------------------------
select lives_ok($$ select backup_set_pin(pg_temp.b('1', 16), pg_temp.b('a', 32), pg_temp.b('5', 32), pg_temp.b('7', 60), false) $$, 'PIN set');
select is(backup_info() ->> 'tries_left', '10', 'ten tries');
select is(backup_info() ->> 'salt', encode(pg_temp.b('1', 16), 'base64'), 'the salt comes back for the PIN');
select is(backup_info() ->> 'made_at', null, 'no file made yet');
select throws_ok($$ select backup_upload(0) $$, 'invalid_backup', 'an empty upload is refused');
select throws_ok($$ select backup_upload(104857601) $$, 'too_large', 'over 100 MB is refused');
insert into paths values ('first', backup_upload(1000));
select ok((select path from paths where name = 'first') like 'backups/' || pg_temp.u('1') || '/%', 'the upload goes in this person''s folder');
reset role;
select is(pg_temp.saved('1', 'backups/elsewhere', 1000), false, 'a path that was not handed out is not taken');
select is(pg_temp.saved('2', (select path from paths where name = 'first'), 1000), false, 'nor someone else''s');
select is(pg_temp.saved('1', (select path from paths where name = 'first'), 1000), true, 'the upload becomes the backup');
select pg_temp.act_as('1');
select is(backup_file(), (select path from paths where name = 'first'), 'and is the file to restore');
select is((backup_info() ->> 'size')::bigint, 1000::bigint, 'with its size');
select isnt(backup_info() ->> 'made_at', null, 'and when');

-- Daily backups replace the file ------------------------------------------------------------------------------
insert into paths values ('abandoned', backup_upload(900));
insert into paths values ('second', backup_upload(1200));
reset role;
select ok(exists (select 1 from private.file_deletions where path = (select path from paths where name = 'abandoned')),
  'an upload never confirmed goes when the next is asked for');
select is(pg_temp.saved('1', (select path from paths where name = 'second'), 1200), true, 'the second backup is saved');
select ok(exists (select 1 from private.file_deletions where path = (select path from paths where name = 'first')),
  'and the first file goes');
select pg_temp.act_as('1');
select is(backup_file(), (select path from paths where name = 'second'), 'the newest file is the one restored');

-- Others ------------------------------------------------------------------------------------------------------
reset role;
select pg_temp.act_as('2');
select is(backup_info(), null, 'someone else sees no backup');
select throws_ok($$ select backup_file() $$, 'not_found', 'and gets no file');
select throws_ok($$ select backup_unlock(pg_temp.b('a', 32)) $$, 'not_found', 'and unlocks nothing');
reset role;
set local role anon;
select throws_ok($$ select backup_info() $$, '42501', null, 'not without signing in');
reset role;
select pg_temp.act_as('1');
select throws_ok($$ select backup_saved(pg_temp.u('1'), 'x', 1) $$, '42501', null, 'a phone cannot claim an upload arrived');
select throws_ok($$ select * from private.backups $$, '42501', null, 'the table itself is closed');

-- Unlocking ---------------------------------------------------------------------------------------------------
select is(backup_unlock(pg_temp.b('b', 32)) ->> 'tries_left', '9', 'a wrong PIN counts');
select is(backup_unlock(pg_temp.b('b', 32)) ->> 'tries_left', '8', 'and another');
select is(backup_unlock(null) ->> 'tries_left', '7', 'no proof is a wrong one');
select is(backup_info() ->> 'tries_left', '7', 'the count is kept');
select is(backup_unlock(pg_temp.b('a', 32)) ->> 'ok', 'true', 'the right PIN unlocks');
select is(backup_unlock(pg_temp.b('a', 32)) ->> 'server_share', encode(pg_temp.b('5', 32), 'base64'), 'giving the share');
select is(backup_unlock(pg_temp.b('a', 32)) ->> 'wrapped_key', encode(pg_temp.b('7', 60), 'base64'), 'and the wrapped key');
select is(backup_info() ->> 'tries_left', '10', 'and the count starts again');
reset role;
select isnt((select proof_hash from private.backups where user_id = pg_temp.u('1')), encode(pg_temp.b('a', 32), 'hex'),
  'the proof is not stored as it came');

-- Changing the PIN --------------------------------------------------------------------------------------------
select pg_temp.act_as('1');
select lives_ok($$ select backup_set_pin(pg_temp.b('2', 16), pg_temp.b('c', 32), pg_temp.b('6', 32), pg_temp.b('8', 60), true) $$,
  'a new PIN on the phone that makes the backups');
select is(backup_file(), (select path from paths where name = 'second'), 'keeps the file');
select is(backup_unlock(pg_temp.b('a', 32)) ->> 'ok', 'false', 'the old PIN no longer works');
select is(backup_unlock(pg_temp.b('c', 32)) ->> 'server_share', encode(pg_temp.b('6', 32), 'base64'), 'the new one does');
select lives_ok($$ select backup_set_pin(pg_temp.b('3', 16), pg_temp.b('d', 32), pg_temp.b('6', 32), pg_temp.b('8', 60), false) $$,
  'a fresh start on a phone without the old key');
select throws_ok($$ select backup_file() $$, 'not_found', 'leaves no file it cannot open');
reset role;
select ok(exists (select 1 from private.file_deletions where path = (select path from paths where name = 'second')),
  'and the old file goes');

-- Ten wrong PINs ----------------------------------------------------------------------------------------------
select pg_temp.act_as('1');
insert into paths values ('third', backup_upload(500));
reset role;
select is(pg_temp.saved('1', (select path from paths where name = 'third'), 500), true, 'another backup');
select pg_temp.act_as('1');
select backup_unlock(pg_temp.b('e', 32)) from generate_series(1, 8);
select is(backup_unlock(pg_temp.b('e', 32)) ->> 'tries_left', '1', 'one try left after nine wrong');
select is(backup_unlock(pg_temp.b('e', 32)), '{"ok": false, "deleted": true, "tries_left": 0}'::jsonb, 'the tenth deletes the backup');
select is(backup_info(), null, 'nothing is left to offer');
reset role;
select ok(exists (select 1 from private.file_deletions where path = (select path from paths where name = 'third')),
  'and its file goes from R2');

-- Turning it off, and deleting the account --------------------------------------------------------------------
select pg_temp.act_as('2');
select lives_ok($$ select backup_set_pin(pg_temp.b('1', 16), pg_temp.b('a', 32), pg_temp.b('5', 32), pg_temp.b('7', 60), false) $$, 'b sets a PIN');
insert into paths values ('b1', backup_upload(300));
reset role;
select is(pg_temp.saved('2', (select path from paths where name = 'b1'), 300), true, 'b has a backup');
select pg_temp.act_as('2');
select lives_ok($$ select backup_delete() $$, 'b turns backup off');
select is(backup_info(), null, 'it is gone');
reset role;
select ok(exists (select 1 from private.file_deletions where path = (select path from paths where name = 'b1')), 'with its file');

select pg_temp.act_as('2');
select lives_ok($$ select backup_set_pin(pg_temp.b('1', 16), pg_temp.b('a', 32), pg_temp.b('5', 32), pg_temp.b('7', 60), false) $$, 'b again');
insert into paths values ('b2', backup_upload(300));
reset role;
select is(pg_temp.saved('2', (select path from paths where name = 'b2'), 300), true, 'with a file');
delete from auth.users where id = pg_temp.u('2');
select ok(not exists (select 1 from private.backups where user_id = pg_temp.u('2')), 'deleting the account deletes the backup');
select ok(exists (select 1 from private.file_deletions where path = (select path from paths where name = 'b2')), 'and its file');

select * from finish();
rollback;
