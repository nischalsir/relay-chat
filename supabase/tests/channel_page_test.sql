begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;
set constraints all immediate;

select no_plan();

insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-0000000009b1', 'pa@example.com', now()),  -- Relay owner
  ('00000000-0000-0000-0000-0000000009b2', 'pb@example.com', now()),  -- runs the channel
  ('00000000-0000-0000-0000-0000000009b3', 'pc@example.com', now());  -- follower
update profiles set username = 'page_' || right(id::text, 1), display_name = 'Page ' || right(id::text, 1)
  where id::text like '00000000-0000-0000-0000-0000000009b_';

create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-0000000009b' || who)::uuid $$;
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object('sub', pg_temp.u(who), 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.channel_request(who text) returns uuid language sql stable security definer as $$
  select r.id from private.channel_requests r where r.user_id = pg_temp.u(who) order by r.created_at desc limit 1
$$;
create function pg_temp.channel() returns uuid language sql stable security definer as $$
  select r.channel_id from private.channel_requests r where r.user_id = pg_temp.u('2') and r.status = 'approved' limit 1
$$;
create function pg_temp.messages() returns integer language sql stable security definer as $$
  select count(*)::int from private.messages m where m.conversation_id = pg_temp.channel()
$$;
create function pg_temp.last_text() returns text language sql stable security definer as $$
  select m.text from private.messages m where m.conversation_id = pg_temp.channel() order by m.seq desc limit 1
$$;
create function pg_temp.last_sender() returns uuid language sql stable security definer as $$
  select m.sender_id from private.messages m where m.conversation_id = pg_temp.channel() order by m.seq desc limit 1
$$;
create function pg_temp.path(name text) returns text language sql stable as $$
  select 'channels/' || pg_temp.channel() || '/' || name || '.webp'
$$;
grant execute on function pg_temp.u(text), pg_temp.act_as(text), pg_temp.channel_request(text), pg_temp.channel(),
  pg_temp.messages(), pg_temp.last_text(), pg_temp.last_sender(), pg_temp.path(text) to public;

insert into private.relay_admins (user_id, role) values (pg_temp.u('1'), 'owner');

-- A channel run by 2, followed by 3.
insert into storage.objects (bucket_id, name, owner_id, metadata) values ('relay-ids',
  pg_temp.u('2')::text || '/11111111-1111-1111-1111-111111111111.webp', pg_temp.u('2')::text,
  '{"mimetype": "image/webp", "size": 1000}');
select pg_temp.act_as('2');
select apply_channel_v2('Book club', 'club', 'Books every month, meetups and short reviews.',
  'Our club outgrew a group chat and needs one place for news.', null, 'Test Person', 'passport',
  pg_temp.u('2')::text || '/11111111-1111-1111-1111-111111111111.webp', null);
reset role;
select pg_temp.act_as('1');
select relay_admin_decide_channel(pg_temp.channel_request('2'), true, null);
reset role;
select pg_temp.act_as('3');
select follow_channel(pg_temp.channel());
reset role;

-- The page --------------------------------------------------------------------------------------------------------
select pg_temp.act_as('2');
select is((get_channel_page(pg_temp.channel()) ->> 'admin')::boolean, true, 'the admin sees admin = true');
select is(get_channel_page(pg_temp.channel()) ->> 'title', 'Book club', 'with the title');
select ok(get_channel_page(pg_temp.channel()) -> 'photo' = 'null'::jsonb, 'no photo yet');
select ok(get_channel_page(pg_temp.channel()) -> 'cover' = 'null'::jsonb, 'no cover yet');
select ok(get_channel_page(pg_temp.channel()) -> 'countdown' = 'null'::jsonb, 'no countdown yet');
select ok(get_channel_page(pg_temp.channel()) -> 'announcement' = 'null'::jsonb, 'no announcement yet');
select is(get_channel_page(gen_random_uuid()), null, 'an unknown channel has no page');

-- Name ------------------------------------------------------------------------------------------------------------
select lives_ok($$ select set_channel_title(pg_temp.channel(), '  New name  ') $$, 'the admin renames it');
select is(get_channel_page(pg_temp.channel()) ->> 'title', 'New name', 'trimmed');
select throws_ok($$ select set_channel_title(pg_temp.channel(), '   ') $$, 'P0001', 'invalid_input', 'a blank name is refused');
select throws_ok($$ select set_channel_title(pg_temp.channel(), repeat('x', 51)) $$, 'P0001', 'invalid_input', '51 characters is too long');
select throws_ok($$ select set_channel_title(gen_random_uuid(), 'x') $$, 'P0001', 'not_found', 'an unknown channel');
reset role;

-- Followers can't change anything ---------------------------------------------------------------------------------
select pg_temp.act_as('3');
select is((get_channel_page(pg_temp.channel()) ->> 'admin')::boolean, false, 'a follower sees admin = false');
select is((get_channel_page(pg_temp.channel()) ->> 'following')::boolean, true, 'and that they follow it');
select throws_ok($$ select set_channel_title(pg_temp.channel(), 'Mine') $$, 'P0001', 'not_admin', 'a follower cannot rename');
select throws_ok($$ select set_channel_photo(pg_temp.channel(), pg_temp.path('00000000-0000-0000-0000-000000000001')) $$,
  'P0001', 'not_admin', 'a follower cannot set the photo');
select throws_ok($$ select set_channel_cover(pg_temp.channel(), pg_temp.path('00000000-0000-0000-0000-000000000001')) $$,
  'P0001', 'not_admin', 'a follower cannot set the cover');
select throws_ok($$ select set_channel_countdown(pg_temp.channel(), 'Mine', now() + interval '1 day') $$,
  'P0001', 'not_admin', 'a follower cannot set a countdown');
reset role;

-- Photo and cover -------------------------------------------------------------------------------------------------
select pg_temp.act_as('2');
select lives_ok($$ select set_channel_photo(pg_temp.channel(), pg_temp.path('11111111-1111-1111-1111-111111111111')) $$, 'the admin sets a photo');
select is(get_channel_page(pg_temp.channel()) ->> 'photo', pg_temp.path('11111111-1111-1111-1111-111111111111'), 'the page has it');
select throws_ok($$ select set_channel_photo(pg_temp.channel(), 'someone/x.webp') $$, 'P0001', 'invalid_input', 'a path outside the channel folder');
select throws_ok(format($$ select set_channel_photo(%L, %L) $$, pg_temp.channel(),
  'channels/' || gen_random_uuid() || '/11111111-1111-1111-1111-111111111111.webp'), 'P0001', 'invalid_input', 'another channel''s folder');
select lives_ok($$ select set_channel_cover(pg_temp.channel(), pg_temp.path('22222222-2222-2222-2222-222222222222')) $$, 'the admin sets a cover');
select is(get_channel_page(pg_temp.channel()) ->> 'cover', pg_temp.path('22222222-2222-2222-2222-222222222222'), 'the page has the cover');
select throws_ok($$ select set_channel_cover(pg_temp.channel(), 'someone/x.webp') $$, 'P0001', 'invalid_input', 'a cover outside the channel folder');
reset role;

select pg_temp.act_as('3');
select is((select other_avatar_path from get_inbox_v2() where conversation_id = pg_temp.channel()),
  pg_temp.path('11111111-1111-1111-1111-111111111111'), 'followers get the photo in their chat list');
select is((select photo from search_channels_v2('New nam') where id = pg_temp.channel()),
  pg_temp.path('11111111-1111-1111-1111-111111111111'), 'and in search');
reset role;

-- Storage: only the channel's admins upload; anyone signed in reads what the page uses --------------------------------
select pg_temp.act_as('3');
select throws_ok(format($$ insert into storage.objects (bucket_id, name, owner) values ('avatars', %L, %L) $$,
  pg_temp.path('33333333-3333-3333-3333-333333333333'), pg_temp.u('3')), '42501', null, 'a follower cannot upload a channel photo');
select throws_ok(format($$ insert into storage.objects (bucket_id, name, owner) values ('covers', %L, %L) $$,
  pg_temp.path('33333333-3333-3333-3333-333333333333'), pg_temp.u('3')), '42501', null, 'a follower cannot upload a channel cover');
reset role;
select pg_temp.act_as('2');
select lives_ok(format($$ insert into storage.objects (bucket_id, name, owner) values ('avatars', %L, %L) $$,
  pg_temp.path('11111111-1111-1111-1111-111111111111'), pg_temp.u('2')), 'the admin uploads the photo');
select lives_ok(format($$ insert into storage.objects (bucket_id, name, owner) values ('covers', %L, %L) $$,
  pg_temp.path('22222222-2222-2222-2222-222222222222'), pg_temp.u('2')), 'the admin uploads the cover');
select throws_ok(format($$ insert into storage.objects (bucket_id, name, owner) values ('avatars', %L, %L) $$,
  'channels/not-a-uuid/x.webp', pg_temp.u('2')), '42501', null, 'a broken channel folder is refused');
reset role;
select pg_temp.act_as('3');
select is((select count(*)::int from storage.objects where bucket_id = 'avatars' and name = pg_temp.path('11111111-1111-1111-1111-111111111111')),
  1, 'a follower can read the channel photo');
select is((select count(*)::int from storage.objects where bucket_id = 'covers' and name = pg_temp.path('22222222-2222-2222-2222-222222222222')),
  1, 'and the cover');
reset role;

-- Countdown -------------------------------------------------------------------------------------------------------
select pg_temp.act_as('2');
select lives_ok($$ select set_channel_countdown(pg_temp.channel(), 'Book fair', now() + interval '2 days') $$, 'the admin sets a countdown');
select is(get_channel_page(pg_temp.channel()) -> 'countdown' ->> 'title', 'Book fair', 'the page shows it');
select is((get_channel_page(pg_temp.channel()) -> 'countdown' ->> 'by_me')::boolean, true, 'set by me');
select throws_ok($$ select set_channel_countdown(pg_temp.channel(), 'Late', now() - interval '1 minute') $$, 'P0001', 'invalid_input', 'a time in the past');
select throws_ok($$ select set_channel_countdown(pg_temp.channel(), 'Far', now() + interval '367 days') $$, 'P0001', 'invalid_input', 'more than a year ahead');
select throws_ok($$ select set_channel_countdown(pg_temp.channel(), '  ', now() + interval '1 day') $$, 'P0001', 'invalid_input', 'a blank title');
select throws_ok($$ select set_channel_countdown(pg_temp.channel(), repeat('x', 61), now() + interval '1 day') $$, 'P0001', 'invalid_input', '61 characters');
reset role;
select pg_temp.act_as('3');
select is((get_channel_page(pg_temp.channel()) -> 'countdown' ->> 'by_me')::boolean, false, 'followers see it, not by them');
reset role;

-- The time comes: one post, once.
update private.conversations set countdown_at = now() - interval '1 minute' where id = pg_temp.channel();
select is(private.post_due_countdowns(), 1, 'one countdown is due');
select is(pg_temp.last_text(), '⏳ Book fair is starting now', 'the channel posts that it is starting');
select is(pg_temp.last_sender(), pg_temp.u('2'), 'from the admin who set it');
select is(private.post_due_countdowns(), 0, 'running again posts nothing');
select pg_temp.act_as('3');
select is(get_channel_page(pg_temp.channel()) -> 'countdown' ->> 'title', 'Book fair', 'it still shows, as happening now');
reset role;
update private.conversations set countdown_at = now() - interval '25 hours' where id = pg_temp.channel();
select pg_temp.act_as('3');
select ok(get_channel_page(pg_temp.channel()) -> 'countdown' = 'null'::jsonb, 'a day later it is gone');
reset role;

-- An admin who stepped down: nothing is posted, and it isn't tried again.
select pg_temp.act_as('2');
select set_channel_countdown(pg_temp.channel(), 'Quiz night', now() + interval '1 hour');
reset role;
update private.conversations set countdown_at = now() - interval '1 minute' where id = pg_temp.channel();
update private.conversation_members set admin = false where conversation_id = pg_temp.channel() and user_id = pg_temp.u('2');
select is(private.post_due_countdowns(), 0, 'nothing posted for a former admin');
select ok((select countdown_posted_at is not null from private.conversations where id = pg_temp.channel()), 'and it is marked done');
select is(private.post_due_countdowns(), 0, 'and not tried again');
update private.conversation_members set admin = true where conversation_id = pg_temp.channel() and user_id = pg_temp.u('2');

select pg_temp.act_as('2');
select lives_ok($$ select set_channel_countdown(pg_temp.channel(), null, null) $$, 'the admin removes the countdown');
select ok(get_channel_page(pg_temp.channel()) -> 'countdown' = 'null'::jsonb, 'gone from the page');

-- Announcement: the pinned post -----------------------------------------------------------------------------------
select send_message('44444444-4444-4444-4444-444444444444', pg_temp.channel(), 'Doors open at 10');
select pin_message(pg_temp.channel(), '44444444-4444-4444-4444-444444444444');
select is(get_channel_page(pg_temp.channel()) -> 'announcement' ->> 'id', '44444444-4444-4444-4444-444444444444', 'the pinned post is the announcement');
select is(get_channel_page(pg_temp.channel()) -> 'announcement' ->> 'text', 'Doors open at 10', 'with its words');
reset role;

-- The job runs every minute.
select is((select count(*)::int from cron.job where jobname = 'channel-countdowns'), 1, 'the countdown job is scheduled');

select * from finish();
rollback;
