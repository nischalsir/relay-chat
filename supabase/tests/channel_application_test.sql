begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;
set constraints all immediate;

select no_plan();

insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-0000000009a1', 'aa@example.com', now()),  -- applicant
  ('00000000-0000-0000-0000-0000000009a2', 'ab@example.com', now()),  -- admin allowed channels
  ('00000000-0000-0000-0000-0000000009a3', 'ac@example.com', now()),  -- admin allowed stars only
  ('00000000-0000-0000-0000-0000000009a4', 'ad@example.com', now());  -- someone else
update profiles set username = 'app_' || right(id::text, 1), display_name = 'App ' || right(id::text, 1)
  where id::text like '00000000-0000-0000-0000-0000000009a_';

create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-0000000009a' || who)::uuid $$;
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object('sub', pg_temp.u(who), 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
-- A file in who's folder: <id>/<n repeated>.webp
create function pg_temp.p(who text, n text) returns text language sql immutable as $$
  select pg_temp.u(who)::text || '/' || repeat(n, 8) || '-' || repeat(n, 4) || '-' || repeat(n, 4) || '-' || repeat(n, 4) || '-' || repeat(n, 12) || '.webp'
$$;
create function pg_temp.file(who text, n text, mime text default 'image/webp', size int default 200000) returns void
language sql security definer as $$
  insert into storage.objects (bucket_id, name, owner_id, metadata)
  values ('relay-ids', pg_temp.p(who, n), pg_temp.u(who)::text, jsonb_build_object('mimetype', mime, 'size', size))
$$;
create function pg_temp.req(who text) returns private.channel_requests language sql stable security definer as $$
  select r.* from private.channel_requests r where r.user_id = pg_temp.u(who) order by r.created_at desc limit 1
$$;
create function pg_temp.queued(path text) returns boolean language sql stable security definer as $$
  select exists (select 1 from private.id_photo_deletions d where d.path = $1)
$$;
create function pg_temp.relay_said(who text) returns text language sql security definer as $$
  select m.text from private.messages m where m.conversation_id = private.relay_chat(pg_temp.u(who))
  order by m.seq desc limit 1
$$;
grant execute on function pg_temp.u(text), pg_temp.act_as(text), pg_temp.p(text, text), pg_temp.req(text),
  pg_temp.queued(text), pg_temp.relay_said(text) to public;

insert into private.relay_admins (user_id, role, sections) values
  (pg_temp.u('2'), 'admin', '{channels}'), (pg_temp.u('3'), 'admin', '{stars}');

select pg_temp.file('1', 'a');                       -- front
select pg_temp.file('1', 'b');                       -- back
select pg_temp.file('1', 'c', 'application/pdf');    -- wrong type
select pg_temp.file('1', 'd');                       -- a new front later
select pg_temp.file('4', 'e');                       -- someone else's

-- Old apps -------------------------------------------------------------------------------------------------------
select pg_temp.act_as('1');
select throws_ok($$ select apply_channel('Old way', null) $$, 'P0001', 'update_required', 'the old apply asks to update');

-- Field checks -----------------------------------------------------------------------------------------------------
create function pg_temp.apply(name text default 'Book club', kind text default 'club',
  about text default 'Monthly book picks, meetup dates and short reviews.',
  why text default 'Our club has grown past one group chat and we want one place for news.',
  link text default null, id_name text default 'Asha Rai', id_type text default 'citizenship',
  front text default null, back text default null) returns uuid language sql as $$
  select apply_channel_v2(name, kind, about, why, link, id_name, id_type, coalesce(front, pg_temp.p('1', 'a')), back)
$$;
grant execute on function pg_temp.apply(text, text, text, text, text, text, text, text, text) to public;

select throws_ok($$ select pg_temp.apply(name => '  ') $$, 'P0001', 'invalid_name', 'a blank name');
select throws_ok($$ select pg_temp.apply(name => repeat('x', 51)) $$, 'P0001', 'invalid_name', 'a 51-character name');
select throws_ok($$ select pg_temp.apply(kind => 'band') $$, 'P0001', 'invalid_input', 'an unknown kind');
select throws_ok($$ select pg_temp.apply(about => repeat('x', 29)) $$, 'P0001', 'invalid_input', 'what you will post, too short');
select throws_ok($$ select pg_temp.apply(about => repeat('x', 301)) $$, 'P0001', 'invalid_input', 'what you will post, too long');
select throws_ok($$ select pg_temp.apply(why => '   ' || repeat('y', 29) || '  ') $$, 'P0001', 'invalid_input', 'why, too short once trimmed');
select throws_ok($$ select pg_temp.apply(why => repeat('y', 301)) $$, 'P0001', 'invalid_input', 'why, too long');
select throws_ok($$ select pg_temp.apply(link => 'www.club.com') $$, 'P0001', 'invalid_input', 'a link without http');
select throws_ok($$ select pg_temp.apply(link => 'https://' || repeat('x', 200)) $$, 'P0001', 'invalid_input', 'a link over 200');
select throws_ok($$ select pg_temp.apply(id_name => 'A') $$, 'P0001', 'invalid_input', 'a one-letter ID name');
select throws_ok($$ select pg_temp.apply(id_name => repeat('A', 81)) $$, 'P0001', 'invalid_input', 'an 81-letter ID name');
select throws_ok($$ select pg_temp.apply(id_type => 'library_card') $$, 'P0001', 'invalid_input', 'an unknown ID type');
select throws_ok($$ select apply_channel_v2('Book club', 'club', repeat('x', 40), repeat('y', 40), null, 'Asha Rai', 'passport', null, null) $$,
  'P0001', 'invalid_file', 'no front photo');
select throws_ok($$ select pg_temp.apply(front => pg_temp.p('4', 'e')) $$, 'P0001', 'invalid_file', 'a photo in someone else''s folder');
select throws_ok($$ select pg_temp.apply(front => pg_temp.p('1', 'f')) $$, 'P0001', 'invalid_file', 'a photo that was never uploaded');
select throws_ok($$ select pg_temp.apply(front => pg_temp.p('1', 'c')) $$, 'P0001', 'invalid_file', 'a file that isn''t a picture');
select throws_ok($$ select pg_temp.apply(back => pg_temp.p('1', 'a')) $$, 'P0001', 'invalid_file', 'the same photo twice');

-- A good application ---------------------------------------------------------------------------------------------
select lives_ok($$ select pg_temp.apply(link => 'https://club.example', back => pg_temp.p('1', 'b')) $$, 'a full application is accepted');
reset role;
select is((pg_temp.req('1')).status, 'pending', 'it waits for review');
select is((pg_temp.req('1')).kind, 'club', 'with its kind');
select is((pg_temp.req('1')).id_type, 'citizenship', 'the ID type');
select is((pg_temp.req('1')).id_front, pg_temp.p('1', 'a'), 'the front photo');
select is((pg_temp.req('1')).id_back, pg_temp.p('1', 'b'), 'the back photo');
select ok((pg_temp.req('1')).consent_at is not null, 'and when they confirmed it is their ID');
select pg_temp.act_as('1');
select throws_ok($$ select pg_temp.apply(front => pg_temp.p('1', 'd')) $$, 'P0001', 'already_applied', 'one open application at a time');
reset role;

-- Who can see the photos -------------------------------------------------------------------------------------------
select pg_temp.act_as('1');
select is((select count(*)::int from storage.objects where bucket_id = 'relay-ids'), 0, 'the applicant can''t read their ID back');
reset role;
select pg_temp.act_as('3');
select is((select count(*)::int from storage.objects where bucket_id = 'relay-ids'), 0, 'an admin without channels can''t');
reset role;
select pg_temp.act_as('4');
select is((select count(*)::int from storage.objects where bucket_id = 'relay-ids'), 0, 'someone else can''t');
reset role;
select pg_temp.act_as('2');
select is((select count(*)::int from storage.objects where bucket_id = 'relay-ids'), 2, 'a channel reviewer sees the two ID photos in use');
reset role;

-- Uploading ----------------------------------------------------------------------------------------------------------
select pg_temp.act_as('4');
select lives_ok(format($$ insert into storage.objects (bucket_id, name, owner_id) values ('relay-ids', %L, %L) $$,
  pg_temp.p('4', '9'), pg_temp.u('4')::text), 'anyone can upload into their own folder');
select throws_ok(format($$ insert into storage.objects (bucket_id, name, owner_id) values ('relay-ids', %L, %L) $$,
  pg_temp.p('1', '9'), pg_temp.u('4')::text), '42501', null, 'but not into someone else''s');
select throws_ok(format($$ select apply_channel_v2('Mine', 'shop', repeat('x', 40), repeat('y', 40), null, 'Dev Lama', 'passport', %L, null) $$,
  pg_temp.p('1', 'a')), 'P0001', 'invalid_file', 'nobody can apply with another person''s photo');
reset role;

-- Asking for more ----------------------------------------------------------------------------------------------------
select pg_temp.act_as('3');
select throws_ok(format($$ select relay_admin_channel_more(%L, 'Clearer photo please') $$, (pg_temp.req('1')).id),
  'P0001', null, 'an admin without channels can''t ask for more');
reset role;
select pg_temp.act_as('2');
select throws_ok(format($$ select relay_admin_channel_more(%L, '  ') $$, (pg_temp.req('1')).id), 'P0001', 'invalid_input', 'asking needs a reason');
select lives_ok(format($$ select relay_admin_channel_more(%L, 'The front photo is blurry.') $$, (pg_temp.req('1')).id), 'a reviewer asks for more');
reset role;
select is((pg_temp.req('1')).status, 'needs_more', 'the application waits for the applicant');
select ok(pg_temp.relay_said('1') like '%The front photo is blurry.%', 'Relay tells them what is needed');
select pg_temp.act_as('2');
select is((select count(*)::int from storage.objects where bucket_id = 'relay-ids'), 2, 'the reviewer can still see the photos');
reset role;

-- Sending again --------------------------------------------------------------------------------------------------------
select pg_temp.act_as('4');
select throws_ok(format($$ select resubmit_channel(%L, 'Book club', 'club', %L, %L, null, 'Asha Rai', 'citizenship', null, null) $$,
  (pg_temp.req('1')).id, repeat('x', 40), repeat('y', 40)), 'P0001', 'not_found', 'nobody else can send it again');
reset role;
select pg_temp.act_as('1');
select lives_ok(format($$ select resubmit_channel(%L, 'Book club', 'club', %L, %L, null, 'Asha Rai', 'citizenship', %L, null) $$,
  (pg_temp.req('1')).id, repeat('x', 40), repeat('y', 40), pg_temp.p('1', 'd')), 'the applicant sends a new front photo');
reset role;
select is((pg_temp.req('1')).status, 'pending', 'back to waiting for review');
select is((pg_temp.req('1')).id_front, pg_temp.p('1', 'd'), 'with the new front');
select is((pg_temp.req('1')).id_back, pg_temp.p('1', 'b'), 'the back kept');
select ok(pg_temp.queued(pg_temp.p('1', 'a')), 'the old front is queued for deletion');
select pg_temp.act_as('1');
select throws_ok(format($$ select resubmit_channel(%L, 'Book club', 'club', %L, %L, null, 'Asha Rai', 'citizenship', null, null) $$,
  (pg_temp.req('1')).id, repeat('x', 40), repeat('y', 40)), 'P0001', 'not_open', 'only after Relay asked for more');
reset role;

-- The review list -------------------------------------------------------------------------------------------------------
select pg_temp.act_as('2');
select is((select r.id_front from relay_admin_channel_requests_v2('pending') r where r.user_id = pg_temp.u('1')), pg_temp.p('1', 'd'),
  'the reviewer sees the photo paths');
select is((select r.why from relay_admin_channel_requests_v2('pending') r where r.user_id = pg_temp.u('1')), repeat('y', 40), 'and why');
select ok((select r.joined_at from relay_admin_channel_requests_v2('pending') r where r.user_id = pg_temp.u('1')) is not null,
  'and how old the account is');
reset role;

-- Their own application --------------------------------------------------------------------------------------------------
select pg_temp.file('2', '7');
select pg_temp.act_as('2');
select lives_ok(format($$ select apply_channel_v2('Admin club', 'other', %L, %L, null, 'Ram Thapa', 'passport', %L, null) $$,
  repeat('x', 40), repeat('y', 40), pg_temp.p('2', '7')), 'an admin applies');
select throws_ok(format($$ select relay_admin_decide_channel(%L, true, null) $$, (pg_temp.req('2')).id), 'P0001', 'own_application',
  'and can''t approve it');
select throws_ok(format($$ select relay_admin_channel_more(%L, 'More please') $$, (pg_temp.req('2')).id), 'P0001', 'own_application',
  'or ask themselves for more');
reset role;

-- Approving forgets the photos --------------------------------------------------------------------------------------------
select pg_temp.act_as('2');
select lives_ok(format($$ select relay_admin_decide_channel(%L, true, null) $$, (pg_temp.req('1')).id), 'the reviewer approves');
reset role;
select is((pg_temp.req('1')).status, 'approved', 'approved');
select ok((pg_temp.req('1')).id_front is null and (pg_temp.req('1')).id_back is null, 'the photo paths are gone');
select ok(pg_temp.queued(pg_temp.p('1', 'd')) and pg_temp.queued(pg_temp.p('1', 'b')), 'both photos are queued for deletion');
select is((pg_temp.req('1')).id_name, 'Asha Rai', 'the name on the ID is kept');
select is((pg_temp.req('1')).id_type, 'citizenship', 'and its type');
select pg_temp.act_as('2');
select is((select count(*)::int from storage.objects where bucket_id = 'relay-ids' and name like pg_temp.u('1')::text || '/%'), 0,
  'the reviewer can''t open them any more');
select is((select count(*)::int from relay_admin_channel_requests_v2('approved') r where r.user_id = pg_temp.u('1') and r.id_front is not null), 0,
  'and the list no longer names them');
reset role;

-- Rejecting forgets them too ------------------------------------------------------------------------------------------------
select pg_temp.file('4', '8');
select pg_temp.act_as('4');
select lives_ok(format($$ select apply_channel_v2('Shop', 'shop', %L, %L, 'http://shop.example', 'Dev Lama', 'licence', %L, null) $$,
  repeat('x', 40), repeat('y', 40), pg_temp.p('4', '8')), 'another person applies');
reset role;
select pg_temp.act_as('2');
select lives_ok(format($$ select relay_admin_decide_channel(%L, false, 'Not a real shop') $$, (pg_temp.req('4')).id), 'the reviewer rejects');
reset role;
select ok((pg_temp.req('4')).id_front is null and pg_temp.queued(pg_temp.p('4', '8')), 'the rejected photo is queued for deletion');

-- Waiting too long ------------------------------------------------------------------------------------------------------------
select pg_temp.file('3', '6');
select pg_temp.act_as('3');
select lives_ok(format($$ select apply_channel_v2('Late', 'news', %L, %L, null, 'Sita KC', 'national_id', %L, null) $$,
  repeat('x', 40), repeat('y', 40), pg_temp.p('3', '6')), 'a third application');
reset role;
update private.channel_requests set submitted_at = now() - interval '31 days' where user_id = pg_temp.u('3');
select private.expire_channel_requests();
select is((pg_temp.req('3')).status, 'rejected', 'after 30 days it is closed');
select is((pg_temp.req('3')).reason, 'It waited too long — please apply again.', 'with a reason');
select ok(pg_temp.queued(pg_temp.p('3', '6')), 'and its photo queued');
select ok(pg_temp.relay_said('3') like '%waited too long%', 'Relay tells them');
select is((select count(*)::int from cron.job where jobname = 'channel-requests-expire'), 1, 'the daily job is scheduled');

-- The cleanup list ---------------------------------------------------------------------------------------------------------------
select pg_temp.file('4', '5');   -- never used
update storage.objects set created_at = now() - interval '2 days' where bucket_id = 'relay-ids' and name = pg_temp.p('4', '5');
select pg_temp.file('2', '4');   -- still pointed at? no: a fresh unused upload, less than a day old
select ok(exists (select 1 from id_files_to_remove(500) f where f.path = pg_temp.p('4', '5')), 'an old unused upload is listed');
select ok(exists (select 1 from id_files_to_remove(500) f where f.path = pg_temp.p('1', 'd')), 'queued photos are listed');
select ok(not exists (select 1 from id_files_to_remove(500) f where f.path = pg_temp.p('2', '4')), 'a fresh upload is left alone');
update storage.objects set created_at = now() - interval '2 days' where bucket_id = 'relay-ids' and name = pg_temp.p('2', '7');
select ok(not exists (select 1 from id_files_to_remove(500) f where f.path = pg_temp.p('2', '7')), 'a photo an open application uses is kept');
select id_files_removed(array[pg_temp.p('1', 'd'), pg_temp.p('1', 'b')]);
select ok(not pg_temp.queued(pg_temp.p('1', 'd')), 'removed files leave the queue');
select pg_temp.act_as('2');
select throws_ok($$ select * from id_files_to_remove(10) $$, '42501', null, 'signed-in people can''t call the cleanup list');
reset role;

select * from finish();
rollback;
