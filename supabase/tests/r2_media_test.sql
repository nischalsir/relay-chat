begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;

select no_plan();

create function pg_temp.accept_everyone() returns trigger language plpgsql as $$ begin new.accepted := true; return new; end $$;
create trigger accept_everyone before insert on private.conversation_members for each row execute function pg_temp.accept_everyone();
create function pg_temp.befriend_everyone() returns trigger language plpgsql as $$
begin
  insert into private.friends (a, b) select least(new.id, u.id), greatest(new.id, u.id) from auth.users u
    where u.id <> new.id and u.id::text like '00000000-0000-0000-0000-%' on conflict do nothing;
  return null;
end $$;
create trigger befriend_everyone after insert on auth.users for each row execute function pg_temp.befriend_everyone();

insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-00000000000a', 'ra@example.com', now()),
  ('00000000-0000-0000-0000-00000000000b', 'rb@example.com', now()),
  ('00000000-0000-0000-0000-00000000000c', 'rc@example.com', now());
update profiles set username = 'r2_' || right(id::text, 1), display_name = 'User ' || right(id::text, 1)
  where id::text ~ '^00000000-0000-0000-0000-00000000000[abc]$';
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object(
    'sub', '00000000-0000-0000-0000-00000000000' || who, 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-00000000000' || who)::uuid $$;
create function pg_temp.m(n int) returns uuid language sql immutable as $$ select ('93000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
grant execute on function pg_temp.act_as(text), pg_temp.u(text), pg_temp.m(int) to public;
create temp table chat (id uuid);
grant all on chat to public;
create function pg_temp.c() returns uuid language sql stable as $$ select id from chat limit 1 $$;
create function pg_temp.p(who text, n int, file text) returns text language sql stable as
  $$ select pg_temp.c() || '/' || pg_temp.u(who) || '/' || pg_temp.m(n) || '/' || file $$;
grant execute on function pg_temp.c(), pg_temp.p(text, int, text) to public;
create function pg_temp.reg() returns int language sql as $$
  select e2e_register(1234, repeat('I', 44), 1, repeat('S', 44), repeat('G', 88), 1, repeat('K', 2092), repeat('G', 88)) $$;
create function pg_temp.env(who text, dev int) returns jsonb language sql immutable as $$
  select jsonb_build_object('user', pg_temp.u(who), 'device', dev, 'kind', 3, 'body', 'x') $$;
-- What the media-link function does after it has seen the file in R2.
create function pg_temp.done(path text, size bigint) returns boolean language plpgsql as $$
declare
  ok boolean;
begin
  execute 'set local role service_role';
  ok := upload_done(path, size);
  execute 'reset role';
  return ok;
end $$;
grant execute on function pg_temp.reg(), pg_temp.env(text, int) to public;

select pg_temp.act_as('a');
insert into chat select open_direct_conversation(pg_temp.u('b'));
select is(pg_temp.reg(), 1, 'a has phone 1');
select is(pg_temp.reg(), 2, 'and phone 2');
reset role;
select pg_temp.act_as('b');
select is(pg_temp.reg(), 1, 'b has phone 1');
select is(pg_temp.reg(), 2, 'and phone 2');
reset role;

-- Asking to upload ------------------------------------------------------------------------------------
select pg_temp.act_as('a');
select lives_ok($$ select allow_upload(pg_temp.p('a', 1, 'f1'), 300000, 'application/octet-stream') $$, 'a member may upload to their own folder');
select lives_ok($$ select allow_upload(pg_temp.p('a', 1, 'f1'), 300000, 'application/octet-stream') $$, 'asking again after a lost connection is fine');
select lives_ok($$ select allow_upload(pg_temp.p('a', 11, 'f2'), 52428800, 'application/octet-stream') $$, '50 MB is allowed');
select throws_ok($$ select allow_upload(pg_temp.p('a', 1, 'f3'), 52428801, 'application/octet-stream') $$, 'P0001', 'too_large', 'more is not');
select throws_ok($$ select allow_upload(pg_temp.p('a', 1, 'f3'), 0, 'application/octet-stream') $$, 'P0001', 'invalid_media', 'nor an empty file');
select throws_ok($$ select allow_upload(pg_temp.p('b', 1, 'f1'), 10, 'application/octet-stream') $$, 'P0001', 'invalid_media', 'not to another''s folder');
select throws_ok($$ select allow_upload('x.jpg', 10, 'application/octet-stream') $$, 'P0001', 'invalid_media', 'not to the root');
select throws_ok($$ select allow_upload(pg_temp.p('a', 1, '../x'), 10, 'application/octet-stream') $$, 'P0001', 'invalid_media', 'no path tricks');
select throws_ok($$ select upload_done(pg_temp.p('a', 1, 'f1'), 300000) $$, '42501', null, 'a phone cannot say its own upload is done');
reset role;
select pg_temp.act_as('c');
select throws_ok($$ select allow_upload(pg_temp.p('c', 1, 'f1'), 10, 'application/octet-stream') $$, 'P0001', 'invalid_media', 'an outsider cannot upload');
reset role;

-- Done, as checked by the function --------------------------------------------------------------------
select is(pg_temp.done(pg_temp.p('a', 11, 'f2'), 999), false, 'a different size is refused');
select is((select count(*)::int from private.uploads where path = pg_temp.p('a', 11, 'f2')), 0, 'and forgotten');
select is((select store from private.file_deletions where path = pg_temp.p('a', 11, 'f2')), 'r2', 'and what did arrive is removed from R2');
select is(pg_temp.done(pg_temp.p('a', 1, 'f1'), 300000), true, 'the right size is done');
select is(pg_temp.done(pg_temp.p('a', 1, 'f1'), 300000), true, 'twice is fine');
select is(pg_temp.done(pg_temp.p('a', 1, 'nothing'), 1), false, 'a file never asked for is not');
select pg_temp.act_as('a');
select throws_ok($$ select allow_upload(pg_temp.p('a', 1, 'f1'), 300000, 'application/octet-stream') $$, 'P0001', 'invalid_media',
  'a finished file cannot be replaced');
select lives_ok($$ select allow_upload(pg_temp.p('a', 1, 't1'), 9000, 'application/octet-stream') $$, 'a thumbnail');
reset role;
select pg_temp.done(pg_temp.p('a', 1, 't1'), 9000);

-- Sending -----------------------------------------------------------------------------------------------
select pg_temp.act_as('a');
select lives_ok($$ select allow_upload(pg_temp.p('a', 2, 'f1'), 10, 'application/octet-stream') $$, 'an upload that never finishes');
select throws_ok($$ select send_encrypted(pg_temp.m(2), pg_temp.c(), 1, jsonb_build_array(pg_temp.env('a', 2), pg_temp.env('b', 1), pg_temp.env('b', 2)),
  null, false, jsonb_build_object('path', pg_temp.p('a', 2, 'f1'))) $$, 'P0001', 'invalid_media', 'cannot be sent');
select lives_ok($$ select send_encrypted(pg_temp.m(1), pg_temp.c(), 1, jsonb_build_array(pg_temp.env('a', 2), pg_temp.env('b', 1), pg_temp.env('b', 2)),
  null, false, jsonb_build_object('path', pg_temp.p('a', 1, 'f1'), 'thumb_path', pg_temp.p('a', 1, 't1'))) $$, 'a finished one can');
reset role;
select is((select string_agg(right(user_id::text, 1) || device_id, ',' order by user_id, device_id) from private.media_recipients
  where message_id = pg_temp.m(1)), 'a2,b1,b2', 'every phone that must get it is remembered');

-- Downloading -------------------------------------------------------------------------------------------
select pg_temp.act_as('c');
select throws_ok($$ select allow_download(pg_temp.p('a', 1, 'f1')) $$, 'P0001', 'not_found', 'an outsider cannot download');
reset role;
select pg_temp.act_as('b');
select is(allow_download(pg_temp.p('a', 1, 'f1')), 'r2', 'the other person downloads from R2');
select lives_ok($$ select media_received(pg_temp.p('a', 1, 't1'), 1) $$, 'a thumbnail receipt is accepted');
reset role;
select is((select count(*)::int from private.media_receipts where message_id = pg_temp.m(1)), 0, 'but means nothing');
select pg_temp.act_as('b');
select lives_ok($$ select media_received(pg_temp.p('a', 1, 'f1'), 1) $$, 'phone 1 has it');
reset role;
select is((select count(*)::int from private.file_deletions where path like '%' || pg_temp.m(1) || '%'), 0, 'phone 2 still needs it');
select pg_temp.act_as('b');
select is(pg_temp.reg(), 3, 'b adds phone 3 after it was sent');
select lives_ok($$ select media_received(pg_temp.p('a', 1, 'f1'), 3) $$, 'phone 3 may say it has it');
reset role;
select is((select count(*)::int from private.file_deletions where path like '%' || pg_temp.m(1) || '%'), 0, 'but it does not count');
select pg_temp.act_as('b');
select lives_ok($$ select media_received(pg_temp.p('a', 1, 'f1'), 2) $$, 'phone 2 has it');
reset role;
select is((select count(*)::int from private.file_deletions where path like '%' || pg_temp.m(1) || '%'), 0, 'a''s other phone still needs it');
select pg_temp.act_as('a');
select lives_ok($$ select media_received(pg_temp.p('a', 1, 'f1'), 2) $$, 'a''s phone 2 has it');
reset role;
select is((select string_agg(path, ',') from private.file_deletions where path like '%' || pg_temp.m(1) || '%'), pg_temp.p('a', 1, 'f1'),
  'once every phone has it, the file leaves R2; its small preview stays');
select isnt((select files_gone_at from private.messages where id = pg_temp.m(1)), null, 'the message knows');
select pg_temp.act_as('b');
select throws_ok($$ select allow_download(pg_temp.p('a', 1, 'f1')) $$, 'P0001', 'gone', 'a phone that comes later is told it is gone');
select lives_ok($$ select media_received(pg_temp.p('a', 1, 'f1'), 1) $$, 'a late receipt is harmless');
select is(allow_download(pg_temp.p('a', 1, 't1')), 'r2', 'the preview can still be fetched, to show and to forward');
reset role;

-- Unsend after it is gone --------------------------------------------------------------------------------
select pg_temp.act_as('a');
select lives_ok($$ select unsend_message(pg_temp.m(1)) $$, 'unsending a delivered photo works');
reset role;
select is((select count(*)::int from private.file_deletions where path like '%' || pg_temp.m(1) || '%'), 2,
  'unsending takes the preview too, and queues nothing twice');

-- A plain (unencrypted) photo: any phone of the other person ----------------------------------------------
select pg_temp.act_as('a');
select allow_upload(pg_temp.p('a', 5, 'photo'), 300000, 'image/jpeg');
reset role;
select pg_temp.done(pg_temp.p('a', 5, 'photo'), 300000);
select pg_temp.act_as('a');
select lives_ok($$ select send_media_message(pg_temp.m(5), pg_temp.c(), 'image', jsonb_build_object('path', pg_temp.p('a', 5, 'photo'))) $$,
  'a plain photo is sent');
select is((select media ->> 'mime_type' from page_messages(pg_temp.c(), null) where id = pg_temp.m(5)), 'image/jpeg', 'with the type that was declared');
reset role;
select pg_temp.act_as('b');
select media_received(pg_temp.p('a', 5, 'photo'));
reset role;
select is((select count(*)::int from private.file_deletions where path = pg_temp.p('a', 5, 'photo')), 1, 'one receipt from the other person is enough');

-- View once keeps its own rule ---------------------------------------------------------------------------
select pg_temp.act_as('a');
select allow_upload(pg_temp.p('a', 6, 'f1'), 1000, 'application/octet-stream');
reset role;
select pg_temp.done(pg_temp.p('a', 6, 'f1'), 1000);
select pg_temp.act_as('a');
select send_encrypted(pg_temp.m(6), pg_temp.c(), 1, jsonb_build_array(pg_temp.env('a', 2), pg_temp.env('b', 1), pg_temp.env('b', 2), pg_temp.env('b', 3)),
  null, false, jsonb_build_object('path', pg_temp.p('a', 6, 'f1'), 'once', 'true'));
reset role;
select pg_temp.act_as('b');
select media_received(pg_temp.p('a', 6, 'f1'), 1);
reset role;
select is((select count(*)::int from private.media_receipts where message_id = pg_temp.m(6)), 0, 'view once records no receipt');

-- 30 days ------------------------------------------------------------------------------------------------
select pg_temp.act_as('a');
select allow_upload(pg_temp.p('a', 7, 'f1'), 1000, 'application/octet-stream');
select allow_upload(pg_temp.p('a', 8, 'f1'), 1000, 'application/octet-stream');
reset role;
select pg_temp.done(pg_temp.p('a', 7, 'f1'), 1000);
select pg_temp.done(pg_temp.p('a', 8, 'f1'), 1000);
select pg_temp.act_as('a');
select send_encrypted(pg_temp.m(n), pg_temp.c(), 1, jsonb_build_array(pg_temp.env('a', 2), pg_temp.env('b', 1), pg_temp.env('b', 2), pg_temp.env('b', 3)),
  null, false, jsonb_build_object('path', pg_temp.p('a', n, 'f1'))) from (values (7), (8)) v(n);
reset role;
update private.messages set sent_at = now() - interval '31 days' where id = pg_temp.m(7);
update private.messages set sent_at = now() - interval '29 days' where id = pg_temp.m(8);
select private.expire_files();
select is((select count(*)::int from private.file_deletions where path = pg_temp.p('a', 7, 'f1')), 1, 'after 30 days a file nobody fetched leaves');
select is((select count(*)::int from private.file_deletions where path = pg_temp.p('a', 8, 'f1')), 0, 'before that it stays');

-- A delivered photo's preview leaves at 30 days -----------------------------------------------------------
select pg_temp.act_as('a');
select allow_upload(pg_temp.p('a', 12, 'photo'), 300000, 'image/jpeg');
select allow_upload(pg_temp.p('a', 12, 'thumb'), 9000, 'image/jpeg');
reset role;
select pg_temp.done(pg_temp.p('a', 12, 'photo'), 300000);
select pg_temp.done(pg_temp.p('a', 12, 'thumb'), 9000);
select pg_temp.act_as('a');
select send_media_message(pg_temp.m(12), pg_temp.c(), 'image',
  jsonb_build_object('path', pg_temp.p('a', 12, 'photo'), 'thumb_path', pg_temp.p('a', 12, 'thumb')));
reset role;
select pg_temp.act_as('b');
select media_received(pg_temp.p('a', 12, 'photo'));
reset role;
select is((select count(*)::int from private.file_deletions where path = pg_temp.p('a', 12, 'thumb')), 0, 'delivered: the preview stays');
update private.messages set sent_at = now() - interval '31 days' where id = pg_temp.m(12);
select private.expire_files();
select private.expire_files();
select is((select count(*)::int from private.file_deletions where path = pg_temp.p('a', 12, 'thumb')), 1, 'and goes at 30 days, once');
select files_removed(array[pg_temp.p('a', 12, 'thumb')]);
select private.expire_files();
select is((select count(*)::int from private.file_deletions where path = pg_temp.p('a', 12, 'thumb')), 0, 'and is not asked for again once removed');

-- Cleanup ------------------------------------------------------------------------------------------------
update private.uploads set at = now() - interval '2 days' where path = pg_temp.p('a', 2, 'f1');
select is((select store from files_to_remove(500) where path = pg_temp.p('a', 2, 'f1')), 'r2', 'an upload never sent is removed from R2 after a day');
select is((select store from files_to_remove(500) where path = pg_temp.p('a', 7, 'f1')), 'r2', 'queued files say where they are');
select files_removed(array[pg_temp.p('a', 2, 'f1')]);
select is((select count(*)::int from private.uploads where path = pg_temp.p('a', 2, 'f1')), 0, 'removed uploads are forgotten');

-- Old files in Supabase ----------------------------------------------------------------------------------
insert into private.messages (id, conversation_id, seq, change_seq, sender_id, type, media)
  select pg_temp.m(9), pg_temp.c(), 900, 900, pg_temp.u('a'), 'image', jsonb_build_object('path', pg_temp.p('a', 9, 'photo'));
select pg_temp.act_as('b');
select is(allow_download(pg_temp.p('a', 9, 'photo')), 'supabase', 'an old file is still fetched from Supabase');
reset role;
update private.messages set sent_at = now() - interval '31 days' where id = pg_temp.m(9);
select private.expire_files();
select is((select store from private.file_deletions where path = pg_temp.p('a', 9, 'photo')), 'supabase', 'and leaves Supabase after 30 days');

-- A sender who deletes their account ----------------------------------------------------------------------
select pg_temp.act_as('a');
select allow_upload(pg_temp.p('a', 10, 'f1'), 1000, 'application/octet-stream');
reset role;
select pg_temp.done(pg_temp.p('a', 10, 'f1'), 1000);
select pg_temp.act_as('a');
select send_encrypted(pg_temp.m(10), pg_temp.c(), 1, jsonb_build_array(pg_temp.env('a', 2), pg_temp.env('b', 1), pg_temp.env('b', 2), pg_temp.env('b', 3)),
  null, false, jsonb_build_object('path', pg_temp.p('a', 10, 'f1')));
reset role;
delete from auth.users where id = pg_temp.u('a');
select pg_temp.act_as('b');
select is(allow_download(pg_temp.p('a', 10, 'f1')), 'r2', 'a file from someone who has left is still fetched from R2');
reset role;
select private.retire_files(pg_temp.m(10));
select is((select store from private.file_deletions where path = pg_temp.p('a', 10, 'f1')), 'r2', 'and is removed from R2 when it goes');

select * from finish();
rollback;
