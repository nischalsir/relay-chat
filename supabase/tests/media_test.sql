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
  ('00000000-0000-0000-0000-00000000000a', 'da@example.com', now()),
  ('00000000-0000-0000-0000-00000000000b', 'db@example.com', now()),
  ('00000000-0000-0000-0000-00000000000c', 'dc@example.com', now());
update profiles set username = 'med_' || right(id::text, 1), display_name = 'User ' || right(id::text, 1)
  where id::text ~ '^00000000-0000-0000-0000-00000000000[abc]$';
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object(
    'sub', '00000000-0000-0000-0000-00000000000' || who, 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-00000000000' || who)::uuid $$;
create function pg_temp.m(n int) returns uuid language sql immutable as $$ select ('30000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
grant execute on function pg_temp.act_as(text), pg_temp.u(text), pg_temp.m(int) to public;
create temp table chat (id uuid);
grant all on chat to public;
create function pg_temp.p(who text, n int, file text) returns text language sql stable as
  $$ select (select id from chat limit 1) || '/' || pg_temp.u(who) || '/' || pg_temp.m(n) || '/' || file $$;
-- What the server records after an upload to R2 that the media-link function has checked.
create function pg_temp.stored(path text, mime text, size bigint) returns void language sql as $$
  insert into private.uploads (path, user_id, size, mime, done) values (path, split_part(path, '/', 2)::uuid, size, mime, true) $$;
grant execute on function pg_temp.p(text, int, text) to public;

select pg_temp.act_as('a');
insert into chat select open_direct_conversation(pg_temp.u('b'));
reset role;
select is((select public from storage.buckets where id = 'chat-media'), false, 'the bucket is private');

-- Uploading ----------------------------------------------------------------------------------------
select pg_temp.act_as('a');
select lives_ok($$ select allow_upload(pg_temp.p('a', 1, 'x.jpg'), 10, 'image/jpeg') $$, 'a member uploads to their own folder');
select throws_ok($$ select allow_upload(pg_temp.p('b', 1, 'x.jpg'), 10, 'image/jpeg') $$, 'P0001', 'invalid_media', 'not to another''s');
select throws_ok($$ select allow_upload('x.jpg', 10, 'image/jpeg') $$, 'P0001', 'invalid_media', 'not to the root');
select throws_ok($$ select allow_upload(pg_temp.p('a', 1, '../x.jpg'), 10, 'image/jpeg') $$, 'P0001', 'invalid_media', 'no path tricks');
select throws_ok($$ insert into storage.objects (bucket_id, name) values ('chat-media', pg_temp.p('a', 1, 'y.jpg')) $$, '42501', null,
  'nobody uploads to Supabase Storage any more');
reset role;
select pg_temp.act_as('c');
select throws_ok($$ select allow_upload(pg_temp.p('c', 1, 'x.jpg'), 10, 'image/jpeg') $$, 'P0001', 'invalid_media', 'an outsider cannot upload');
reset role;

-- Sending ------------------------------------------------------------------------------------------
select pg_temp.stored(pg_temp.p('a', 1, 'photo.jpg'), 'image/jpeg', 300000);
select pg_temp.stored(pg_temp.p('a', 1, 'thumb.jpg'), 'image/jpeg', 9000);
select pg_temp.act_as('a');
select lives_ok($$ select send_media_message(pg_temp.m(1), (select id from chat), 'image', jsonb_build_object(
  'path', pg_temp.p('a', 1, 'photo.jpg'), 'thumb_path', pg_temp.p('a', 1, 'thumb.jpg'), 'size_bytes', 1, 'mime_type', 'video/mp4',
  'file_name', 'trip.jpg', 'width', 1600, 'height', 'tall', 'evil', 'x'), '  the trail ') $$, 'a photo is sent');
select is((select text from page_messages((select id from chat), null)), 'the trail', 'with its caption');
select is((select media ->> 'size_bytes' from page_messages((select id from chat), null)), '300000', 'size comes from the server');
select is((select media ->> 'mime_type' from page_messages((select id from chat), null)), 'image/jpeg', 'and so does the type');
select is((select media ? 'evil' or media ? 'height' from page_messages((select id from chat), null)), false, 'unknown and bad fields are dropped');
select lives_ok($$ select send_media_message(pg_temp.m(1), (select id from chat), 'image', '{}') $$, 'a retry is fine');
select throws_ok($$ select send_media_message(pg_temp.m(2), (select id from chat), 'image', jsonb_build_object('path', pg_temp.p('a', 2, 'gone.jpg'))) $$,
  'P0001', 'invalid_media', 'the file must exist');
select throws_ok($$ select send_media_message(pg_temp.m(2), (select id from chat), 'image', jsonb_build_object('path', pg_temp.p('a', 1, 'photo.jpg'))) $$,
  'P0001', 'invalid_media', 'another message''s file cannot be reused');
select throws_ok($$ select send_media_message(pg_temp.m(2), (select id from chat), 'image', null) $$, 'P0001', 'invalid_media', 'media is needed');
select throws_ok($$ select send_media_message(pg_temp.m(2), (select id from chat), 'text', null, 'x') $$, 'P0001', 'invalid_message', 'text goes the other way');
select throws_ok($$ select send_media_message(pg_temp.m(2), (select id from chat), 'system', '{}') $$, 'P0001', 'invalid_message', 'no invented kinds');
reset role;
select pg_temp.stored(pg_temp.p('a', 3, 'big.jpg'), 'image/jpeg', 11 * 1024 * 1024);
select pg_temp.stored(pg_temp.p('a', 4, 'page.html'), 'text/html', 100);
select pg_temp.stored(pg_temp.p('a', 5, 'clip.mp4'), 'video/mp4', 4000000);
select pg_temp.stored(pg_temp.p('a', 5, 'thumb.jpg'), 'text/html', 100);
select pg_temp.act_as('a');
select throws_ok($$ select send_media_message(pg_temp.m(3), (select id from chat), 'image', jsonb_build_object('path', pg_temp.p('a', 3, 'big.jpg'))) $$, 'P0001', 'invalid_media', 'a photo has a size limit');
select throws_ok($$ select send_media_message(pg_temp.m(4), (select id from chat), 'image', jsonb_build_object('path', pg_temp.p('a', 4, 'page.html'))) $$, 'P0001', 'invalid_media', 'a page is not a photo');
select lives_ok($$ select send_media_message(pg_temp.m(4), (select id from chat), 'file', jsonb_build_object('path', pg_temp.p('a', 4, 'page.html'))) $$, 'but any document may be sent as a file');
select throws_ok($$ select send_media_message(pg_temp.m(5), (select id from chat), 'video', jsonb_build_object('path', pg_temp.p('a', 5, 'clip.mp4'), 'thumb_path', pg_temp.p('a', 5, 'thumb.jpg'))) $$, 'P0001', 'invalid_media', 'a thumbnail must be a picture');
select lives_ok($$ select send_media_message(pg_temp.m(5), (select id from chat), 'video', jsonb_build_object('path', pg_temp.p('a', 5, 'clip.mp4'), 'duration_ms', 9000)) $$, 'a video is sent');
select throws_ok($$ select edit_message(pg_temp.m(5), 'x') $$, 'P0001', 'not_allowed', 'media is not edited');
reset role;
select pg_temp.act_as('c');
select throws_ok($$ select send_media_message(pg_temp.m(9), (select id from chat), 'image', '{}') $$, 'P0001', 'not_found', 'an outsider cannot send');
select throws_ok($$ select allow_download(pg_temp.p('a', 1, 'photo.jpg')) $$, 'P0001', 'not_found', 'or load any file');
reset role;

-- Reading ------------------------------------------------------------------------------------------
select pg_temp.act_as('b');
select is(allow_download(pg_temp.p('a', 1, 'photo.jpg')), 'r2', 'the other member can load the photo');
select is(allow_download(pg_temp.p('a', 1, 'thumb.jpg')), 'r2', 'and its thumbnail');
select throws_ok($$ select allow_download(pg_temp.p('a', 3, 'big.jpg')) $$, 'P0001', 'not_found', 'but not an upload that was never sent');
select is((select last_message ->> 'type' from get_inbox()), 'video', 'the chat list knows the kind');

-- Unsend -------------------------------------------------------------------------------------------
reset role;
select pg_temp.act_as('a');
select lives_ok($$ select unsend_message(pg_temp.m(1)) $$, 'a photo is unsent');
select is((select media is null and text is null from sync_messages((select id from chat), 0) where id = pg_temp.m(1)), true, 'its description is gone');
reset role;
select is((select count(*)::int from private.file_deletions where path like '%' || pg_temp.m(1) || '%'), 2, 'both files are queued for removal');
select pg_temp.act_as('b');
select throws_ok($$ select allow_download(pg_temp.p('a', 1, 'photo.jpg')) $$, 'P0001', null, 'and can no longer be loaded at once');
select hide_message(pg_temp.m(5));
select is((select media from sync_messages((select id from chat), 0) where id = pg_temp.m(5)), null, 'a hidden message sends no media');
select throws_ok($$ select * from files_to_remove(10) $$, '42501', null, 'users cannot list files to remove');
reset role;

-- Cleanup ------------------------------------------------------------------------------------------
update private.uploads set at = now() - interval '2 days' where path in (pg_temp.p('a', 3, 'big.jpg'), pg_temp.p('a', 5, 'clip.mp4'));
set local role service_role;
select ok(pg_temp.p('a', 3, 'big.jpg') in (select path from files_to_remove(100)), 'an old unused upload is removed');
select ok(pg_temp.p('a', 5, 'clip.mp4') not in (select path from files_to_remove(100)), 'a file in use is not');
select ok(pg_temp.p('a', 1, 'photo.jpg') in (select path from files_to_remove(100)), 'an unsent one is');
reset role;

-- View once and stickers ---------------------------------------------------------------------------
select pg_temp.stored(pg_temp.p('a', 70, 'photo'), 'image/jpeg', 5000);
select pg_temp.stored(pg_temp.p('a', 70, 'thumb.jpg'), 'image/jpeg', 500);
select pg_temp.stored(pg_temp.p('a', 71, 'photo'), 'image/webp', 5000);
select pg_temp.stored(pg_temp.p('a', 72, 'photo'), 'image/jpeg', 5000);
select pg_temp.act_as('a');
select is((select media ->> 'once' from send_media_message(pg_temp.m(70), (select id from chat), 'image', jsonb_build_object(
  'path', pg_temp.p('a', 70, 'photo'), 'thumb_path', pg_temp.p('a', 70, 'thumb.jpg'), 'once', true), 'only you')), 'true', 'a view-once photo');
select is((select media ? 'thumb_path' from page_messages((select id from chat), null) where id = pg_temp.m(70)), false, 'has no small copy to peek at');
select throws_ok($$ select allow_download(pg_temp.p('a', 70, 'photo')) $$, 'P0001', 'not_found', 'its sender cannot look again');
select throws_ok($$ select open_once(pg_temp.m(70)) $$, 'P0001', 'not_allowed', 'or open it');
select is((select media ->> 'sticker' from send_media_message(pg_temp.m(71), (select id from chat), 'image', jsonb_build_object(
  'path', pg_temp.p('a', 71, 'photo'), 'sticker', true))), 'true', 'a sticker');
select is((select media ? 'sticker' from send_media_message(pg_temp.m(72), (select id from chat), 'image', jsonb_build_object(
  'path', pg_temp.p('a', 72, 'photo'), 'sticker', true))), false, 'a photo is not a sticker');
reset role;
select pg_temp.act_as('c');
select throws_ok($$ select open_once(pg_temp.m(70)) $$, 'P0001', 'not_found', 'an outsider cannot open it');
reset role;
select pg_temp.act_as('b');
select is(allow_download(pg_temp.p('a', 70, 'photo')), 'r2', 'the other can load it');
select is((select media from open_once(pg_temp.m(70))), '{"once": true, "opened": true}'::jsonb, 'and open it');
select is((select text from page_messages((select id from chat), null) where id = pg_temp.m(70)), null, 'its caption goes too');
select throws_ok($$ select allow_download(pg_temp.p('a', 70, 'photo')) $$, 'P0001', null, 'then never again');
select throws_ok($$ select open_once(pg_temp.m(70)) $$, 'P0001', 'already_opened', 'not twice');
select throws_ok($$ select open_once(pg_temp.m(72)) $$, 'P0001', 'not_allowed', 'other photos are not opened this way');
reset role;
select is((select count(*)::int from private.file_deletions where path = pg_temp.p('a', 70, 'photo')), 1, 'the file is queued for removal');
select pg_temp.act_as('a');
select is((select media ->> 'opened' from sync_messages((select id from chat), 0) where id = pg_temp.m(70)), 'true', 'the sender sees it was opened');
select lives_ok($$ select unsend_message(pg_temp.m(70)) $$, 'and may still unsend it');
reset role;

-- Notifications ------------------------------------------------------------------------------------
select pg_temp.act_as('b');
select register_device('device-b-0001', 'Phone', '1.0', true);
reset role;
select pg_temp.stored(pg_temp.p('a', 11, 'photo'), 'image/jpeg', 1000);
select pg_temp.stored(pg_temp.p('a', 12, 'photo'), 'image/jpeg', 1000);
select pg_temp.act_as('a');
select send_media_message(pg_temp.m(11), (select id from chat), 'image', jsonb_build_object('path', pg_temp.p('a', 11, 'photo')));
reset role;
update user_settings set show_preview = false where user_id = pg_temp.u('b');
select pg_temp.act_as('a');
select send_media_message(pg_temp.m(12), (select id from chat), 'image', jsonb_build_object('path', pg_temp.p('a', 12, 'photo')), 'secret');
reset role;
select is((select payload ->> 'type' from private.push_outbox where dedupe_key like 'message:' || pg_temp.m(11) || '%'), 'image', 'a push says it is a photo');
select is((select (payload ->> 'type') || (payload ->> 'preview') from private.push_outbox where dedupe_key like 'message:' || pg_temp.m(12) || '%'), '', 'but not with previews off');

-- Blocked ------------------------------------------------------------------------------------------
select pg_temp.act_as('b');
select block_user(pg_temp.u('a'));
reset role;
select pg_temp.act_as('a');
select throws_ok($$ select allow_upload(pg_temp.p('a', 20, 'x.jpg'), 10, 'image/jpeg') $$, 'P0001', 'invalid_media', 'the blocked cannot upload');

select * from finish();
rollback;
