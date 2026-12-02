begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;

select no_plan();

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
  ('00000000-0000-0000-0000-00000000000a', 'ga@example.com', now()),
  ('00000000-0000-0000-0000-00000000000b', 'gb@example.com', now()),
  ('00000000-0000-0000-0000-00000000000c', 'gc@example.com', now());
update profiles set username = 'gif_' || right(id::text, 1), display_name = 'User ' || right(id::text, 1)
  where id::text ~ '^00000000-0000-0000-0000-00000000000[abc]$';
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object(
    'sub', '00000000-0000-0000-0000-00000000000' || who, 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-00000000000' || who)::uuid $$;
create function pg_temp.m(n int) returns uuid language sql immutable as $$ select ('90000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
grant execute on function pg_temp.act_as(text), pg_temp.u(text), pg_temp.m(int) to public;
create temp table chat (id uuid);
grant all on chat to public;
create function pg_temp.c() returns uuid language sql stable as $$ select id from chat limit 1 $$;
grant execute on function pg_temp.c() to public;

select pg_temp.act_as('a');
insert into chat select open_direct_conversation(pg_temp.u('b'));
reset role;
select pg_temp.act_as('b');
select register_device('device-gif-b-1', 'Phone', '1.0', true);
reset role;
select pg_temp.act_as('a');

-- GIFs, stickers and memes ------------------------------------------------------------------------------
select is((select media ->> 'url' from send_gif(pg_temp.m(1), pg_temp.c(),
  '{"kind": "gif", "url": "https://static.klipy.com/ii/abc123/def.webp", "gif": "https://static.klipy.com/ii/abc123/def.gif", "width": 220, "height": 180, "slug": "happy-dance", "title": " Happy dance "}')),
  'https://static.klipy.com/ii/abc123/def.webp', 'a GIF is sent');
select is((select type from sync_messages(pg_temp.c(), 0) where id = pg_temp.m(1)), 'gif', 'as a GIF');
select is((select media ->> 'title' from sync_messages(pg_temp.c(), 0) where id = pg_temp.m(1)), 'Happy dance', 'its name is tidied');
select is((select text from sync_messages(pg_temp.c(), 0) where id = pg_temp.m(1)), null, 'with no words');
select is((select media ->> 'kind' from send_gif(pg_temp.m(2), pg_temp.c(),
  '{"kind": "sticker", "url": "https://static.klipy.com/ii/s1", "width": 189, "height": 200}')), 'sticker', 'a sticker is sent');
reset role;
select is((select payload ->> 'type' from private.push_outbox where payload ->> 'messageId' = pg_temp.m(1)::text), 'gif', 'the notification says GIF');
select is((select payload ->> 'type' from private.push_outbox where payload ->> 'messageId' = pg_temp.m(2)::text), 'sticker', 'and announced as one');
select pg_temp.act_as('a');
select is((select media ->> 'kind' from send_gif(pg_temp.m(3), pg_temp.c(),
  '{"kind": "meme", "url": "https://static.klipy.com/ii/m1", "width": 498, "height": 467}', pg_temp.m(1), true)), 'meme', 'a meme is forwarded as a reply');
select is((select forwarded from sync_messages(pg_temp.c(), 0) where id = pg_temp.m(3)), true, 'marked forwarded');

select throws_ok($$ select send_gif(pg_temp.m(10), pg_temp.c(), '{"kind": "gif", "url": "https://evil.example.com/x.gif", "width": 10, "height": 10}') $$,
  'P0001', 'invalid_media', 'only KLIPY addresses');
select throws_ok($$ select send_gif(pg_temp.m(11), pg_temp.c(), '{"kind": "gif", "url": "https://klipy.com.evil.io/x.gif", "width": 10, "height": 10}') $$,
  'P0001', 'invalid_media', 'not a look-alike');
select throws_ok($$ select send_gif(pg_temp.m(12), pg_temp.c(), '{"kind": "gif", "url": "http://static.klipy.com/x.gif", "width": 10, "height": 10}') $$,
  'P0001', 'invalid_media', 'only https');
select throws_ok($$ select send_gif(pg_temp.m(13), pg_temp.c(), '{"kind": "gif", "url": "https://static.klipy.com/x\".gif", "width": 10, "height": 10}') $$,
  'P0001', 'invalid_media', 'no odd characters');
select throws_ok($$ select send_gif(pg_temp.m(14), pg_temp.c(), '{"kind": "video", "url": "https://static.klipy.com/x.gif", "width": 10, "height": 10}') $$,
  'P0001', 'invalid_media', 'a known kind only');
select throws_ok($$ select send_gif(pg_temp.m(15), pg_temp.c(), '{"kind": "gif", "url": "https://static.klipy.com/x.gif", "width": 0, "height": 10}') $$,
  'P0001', 'invalid_media', 'a real size');
select throws_ok($$ select send_gif(pg_temp.m(16), pg_temp.c(), '{"kind": "gif", "url": "https://static.klipy.com/x.gif", "width": "big", "height": 10}') $$,
  'P0001', 'invalid_media', 'a number for the size');
select throws_ok($$ select send_gif(pg_temp.m(17), pg_temp.c(), '{"kind": "gif", "url": "https://static.klipy.com/x.gif", "gif": "https://evil.example.com/y", "width": 5, "height": 10}') $$,
  'P0001', 'invalid_media', 'the GIF fallback is checked too');
select throws_ok($$ select send_gif(pg_temp.m(18), pg_temp.c(), null) $$, 'P0001', 'invalid_media', 'something must be sent');
select throws_ok($$ select post_message(pg_temp.m(19), pg_temp.c(), 'gif', null, '{"kind": "gif", "url": "https://static.klipy.com/x", "width": 5, "height": 5}') $$,
  '42883', null, 'only through send_gif');
select is((select media ->> 'url' from send_gif(pg_temp.m(1), pg_temp.c(),
  '{"kind": "gif", "url": "https://static.klipy.com/ii/other", "width": 1, "height": 1}')), 'https://static.klipy.com/ii/abc123/def.webp', 'a retry returns the first');

-- An outsider
reset role;
select pg_temp.act_as('c');
select throws_ok($$ select send_gif(pg_temp.m(20), pg_temp.c(), '{"kind": "gif", "url": "https://static.klipy.com/x", "width": 5, "height": 5}') $$,
  'P0001', 'not_found', 'an outsider cannot');
reset role;
set local role anon;
select throws_ok($$ select send_gif(pg_temp.m(21), pg_temp.c(), '{"kind": "gif", "url": "https://static.klipy.com/x", "width": 5, "height": 5}') $$,
  '42501', null, 'anon cannot');
reset role;

-- Unsending one clears it for both.
select pg_temp.act_as('a');
select unsend_message(pg_temp.m(1));
select is((select media from sync_messages(pg_temp.c(), 0) where id = pg_temp.m(1)), null, 'an unsent GIF leaves nothing behind');
reset role;

select * from finish();
rollback;
