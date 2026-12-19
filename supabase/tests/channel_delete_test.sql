begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;
set constraints all immediate;

select no_plan();

insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-0000000009d1', 'da@example.com', now()),  -- Relay owner
  ('00000000-0000-0000-0000-0000000009d2', 'db@example.com', now()),  -- runs the channel
  ('00000000-0000-0000-0000-0000000009d3', 'dc@example.com', now()),  -- follower
  ('00000000-0000-0000-0000-0000000009d4', 'dd@example.com', now()),  -- nobody
  ('00000000-0000-0000-0000-0000000009d5', 'de@example.com', now());  -- admin without channels
update profiles set username = 'del_' || right(id::text, 1), display_name = 'Del ' || right(id::text, 1)
  where id::text like '00000000-0000-0000-0000-0000000009d_';

create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-0000000009d' || who)::uuid $$;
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


create function pg_temp.asked() returns uuid language sql stable security definer as $$
  select d.id from private.channel_deletions d order by d.created_at desc, d.id limit 1
$$;
create function pg_temp.state() returns text language sql stable security definer as $$
  select d.status from private.channel_deletions d where d.id = pg_temp.asked()
$$;
create function pg_temp.relay_text(who text) returns text language sql stable security definer as $$
  select m.text from private.messages m where m.type = 'relay' and m.conversation_id = private.relay_chat(pg_temp.u(who)) order by m.seq desc limit 1
$$;
create function pg_temp.row_title(chat uuid) returns text language sql stable as $$
  select i.title from get_inbox_v2() i where i.conversation_id = chat
$$;
create table pg_temp.kept (channel uuid, request uuid);
insert into pg_temp.kept select pg_temp.channel(), null;
create function pg_temp.ch() returns uuid language sql stable security definer as $$ select k.channel from pg_temp.kept k limit 1 $$;
grant execute on function pg_temp.asked(), pg_temp.state(), pg_temp.relay_text(text), pg_temp.row_title(uuid), pg_temp.ch() to public;
insert into private.relay_admins (user_id, role, sections) values (pg_temp.u('5'), 'admin', array['inbox']);

-- Who can ask -------------------------------------------------------------------------------------------------------
select pg_temp.act_as('2');
select is((get_channel_page(pg_temp.ch()) ->> 'owner')::boolean, true, 'the person who started it is the owner');
select is((get_channel_page(pg_temp.ch()) ->> 'held')::boolean, false, 'nothing is waiting');
select throws_ok($$ select request_channel_deletion(gen_random_uuid(), null) $$, 'P0001', 'not_found', 'an unknown channel');
select throws_ok($$ select request_channel_deletion(pg_temp.ch(), repeat('x', 301)) $$, 'P0001', 'invalid_input', 'a reason over 300');
select throws_ok($$ select cancel_channel_deletion(pg_temp.ch()) $$, 'P0001', 'not_found', 'nothing to cancel yet');
reset role;
select pg_temp.act_as('3');
select is((get_channel_page(pg_temp.ch()) ->> 'owner')::boolean, false, 'a follower is not');
select throws_ok($$ select request_channel_deletion(pg_temp.ch(), null) $$, 'P0001', 'not_owner', 'a follower cannot ask');
reset role;
update private.conversation_members set admin = true where conversation_id = pg_temp.ch() and user_id = pg_temp.u('3');
select pg_temp.act_as('3');
select throws_ok($$ select request_channel_deletion(pg_temp.ch(), null) $$, 'P0001', 'not_owner', 'nor can another admin of the channel');
reset role;
update private.conversation_members set admin = false where conversation_id = pg_temp.ch() and user_id = pg_temp.u('3');

-- Asking puts it on hold --------------------------------------------------------------------------------------------
select pg_temp.act_as('2');
select send_message('00000000-0000-0000-0000-0000000d0001', pg_temp.ch(), 'First post');
select set_channel_countdown(pg_temp.ch(), 'Fair', now() + interval '1 day');
select lives_ok($$ select request_channel_deletion(pg_temp.ch(), '  We closed  ') $$, 'the owner asks');
select is(pg_temp.state(), 'pending', 'it waits');
select throws_ok($$ select request_channel_deletion(pg_temp.ch(), null) $$, 'P0001', 'already_asked', 'once at a time');
select is((get_channel_page(pg_temp.ch()) ->> 'held')::boolean, true, 'the page says so');
select is(pg_temp.row_title(pg_temp.ch()), 'Book club · Deleted', 'and the chat list');
select ok(pg_temp.relay_text('2') like '%Book club%', 'Relay tells the owner');
select throws_ok($$ select send_message('00000000-0000-0000-0000-0000000d0002', pg_temp.ch(), 'Second') $$, 'P0001', 'channel_deleted', 'no new posts');
select throws_ok($$ select edit_message('00000000-0000-0000-0000-0000000d0001', 'Edited') $$, 'P0001', 'channel_deleted', 'no edits');
select throws_ok($$ select set_channel_title(pg_temp.ch(), 'New') $$, 'P0001', 'channel_deleted', 'no page changes');
select throws_ok($$ select set_channel_about(pg_temp.ch(), 'New') $$, 'P0001', 'channel_deleted', 'no new description');
reset role;
select throws_ok($$ insert into private.messages (id, conversation_id, seq, change_seq, sender_id, type, text)
  values (gen_random_uuid(), pg_temp.ch(), 900, 900, pg_temp.u('2'), 'text', 'x') $$, 'P0001', 'channel_deleted', 'whatever wrote it');
select pg_temp.act_as('3');
select is(pg_temp.row_title(pg_temp.ch()), 'Book club · Deleted', 'followers see it as deleted');
select is(pg_temp.relay_text('3') is null or pg_temp.relay_text('3') not like '%Book club%', true, 'without a message');
select throws_ok($$ select set_reaction('00000000-0000-0000-0000-0000000d0001', '❤️') $$, 'P0001', 'channel_deleted', 'no reactions');
reset role;
select pg_temp.act_as('4');
select throws_ok($$ select follow_channel(pg_temp.ch()) $$, 'P0001', 'channel_deleted', 'no new followers');
select is((select count(*)::int from search_channels('Book club') s where s.id = pg_temp.ch()), 0, 'search leaves it out');
select is((select count(*)::int from search_channels_v2('Book club') s where s.id = pg_temp.ch()), 0, 'both searches');
reset role;

-- A countdown that runs out on hold, beside another channel's --------------------------------------------------------
insert into private.conversations (id, type, title, created_by, countdown_title, countdown_at, countdown_by, last_message_at)
  values ('00000000-0000-0000-0000-0000000dc001', 'channel', 'Other one', pg_temp.u('4'), 'Other', now() - interval '1 minute', pg_temp.u('4'), now());
insert into private.conversation_members (conversation_id, user_id, accepted, admin) values ('00000000-0000-0000-0000-0000000dc001', pg_temp.u('4'), true, true);
update private.conversations set countdown_at = now() - interval '1 minute' where id = pg_temp.ch();
select lives_ok($$ select private.post_due_countdowns() $$, 'countdowns still run');
select is((select count(*)::int from private.messages m where m.conversation_id = '00000000-0000-0000-0000-0000000dc001'), 1, 'the other channel posts');
select is((select count(*)::int from private.messages m where m.conversation_id = pg_temp.ch()), 1, 'the held one does not');

-- Reviewing ---------------------------------------------------------------------------------------------------------
select pg_temp.act_as('3');
select throws_ok($$ select * from relay_admin_channel_deletions() $$, 'P0001', null, 'not for everyone');
select throws_ok($$ select relay_admin_decide_channel_deletion(pg_temp.asked(), true, null) $$, 'P0001', null, 'nor deciding');
reset role;
select pg_temp.act_as('5');
select throws_ok($$ select * from relay_admin_channel_deletions() $$, 'P0001', null, 'an admin without channels cannot list');
select throws_ok($$ select relay_admin_decide_channel_deletion(pg_temp.asked(), true, null) $$, 'P0001', null, 'or decide');
reset role;
select pg_temp.act_as('1');
select is((select count(*)::int from relay_admin_channel_deletions()), 1, 'one waits');
select is((select title || '/' || username || '/' || followers || '/' || posts || '/' || reason from relay_admin_channel_deletions()),
  'Book club/del_2/2/1/We closed', 'with what an admin needs');
select is((relay_admin_overview() ->> 'channelRequests')::int, 1, 'it counts in the badge');
select throws_ok($$ select relay_admin_decide_channel_deletion(gen_random_uuid(), true, null) $$, 'P0001', 'not_found', 'an unknown request');
select lives_ok($$ select relay_admin_decide_channel_deletion(pg_temp.asked(), false, 'Talk to us first') $$, 'turned down');
select throws_ok($$ select relay_admin_decide_channel_deletion(pg_temp.asked(), true, null) $$, 'P0001', 'already_decided', 'only once');
reset role;
select ok(pg_temp.relay_text('2') like '%Talk to us first%', 'the owner gets the reason');
select pg_temp.act_as('2');
select is(pg_temp.row_title(pg_temp.ch()), 'Book club', 'the name is back');
select lives_ok($$ select send_message('00000000-0000-0000-0000-0000000d0003', pg_temp.ch(), 'We are back') $$, 'and posting works');
reset role;
select private.post_due_countdowns();
select is((select count(*)::int from private.messages m where m.conversation_id = pg_temp.ch()), 2, 'the old countdown does not post late');

-- Changing my mind ----------------------------------------------------------------------------------------------------
select pg_temp.act_as('2');
select request_channel_deletion(pg_temp.ch(), null);
reset role;
select pg_temp.act_as('3');
select throws_ok($$ select cancel_channel_deletion(pg_temp.ch()) $$, 'P0001', 'not_owner', 'a follower cannot cancel it');
reset role;
select pg_temp.act_as('2');
select lives_ok($$ select cancel_channel_deletion(pg_temp.ch()) $$, 'the owner keeps the channel');
select is((get_channel_page(pg_temp.ch()) ->> 'held')::boolean, false, 'no longer on hold');
reset role;
select pg_temp.act_as('1');
select is((select count(*)::int from relay_admin_channel_deletions()), 0, 'nothing left to decide');
reset role;

-- Not my own ------------------------------------------------------------------------------------------------------------
select pg_temp.act_as('2');
select request_channel_deletion(pg_temp.ch(), null);
reset role;
insert into private.relay_admins (user_id, role, sections) values (pg_temp.u('2'), 'admin', array['channels']);
select pg_temp.act_as('2');
select throws_ok($$ select relay_admin_decide_channel_deletion(pg_temp.asked(), true, null) $$, 'P0001', 'own_application', 'never my own request');
reset role;

-- Files: in use stays, a deleted channel's goes ------------------------------------------------------------------------
update private.conversations set photo_path = 'channels/' || id || '/11111111-1111-1111-1111-111111111111.webp',
  cover_path = 'channels/' || id || '/22222222-2222-2222-2222-222222222222.webp' where id = pg_temp.ch();
insert into storage.objects (bucket_id, name, created_at) values
  ('avatars', 'channels/' || pg_temp.ch() || '/11111111-1111-1111-1111-111111111111.webp', now() - interval '2 days'),
  ('covers', 'channels/' || pg_temp.ch() || '/22222222-2222-2222-2222-222222222222.webp', now() - interval '2 days'),
  ('avatars', 'channels/' || pg_temp.ch() || '/33333333-3333-3333-3333-333333333333.webp', now() - interval '2 days'),
  ('avatars', 'channels/' || pg_temp.ch() || '/44444444-4444-4444-4444-444444444444.webp', now()),
  ('avatars', pg_temp.u('3') || '/55555555-5555-5555-5555-555555555555.webp', now() - interval '2 days');
select is((select array_agg(right(f.path, 41) order by f.path) from private.channel_files_to_remove(100) f where f.path like '%' || pg_temp.ch() || '%'),
  array['33333333-3333-3333-3333-333333333333.webp'], 'only the unused, day-old file');
select is((select count(*)::int from private.channel_files_to_remove(100) f where f.path not like 'channels/%'), 0, 'never a person''s photo');

-- Approved: gone for good ------------------------------------------------------------------------------------------------
select pg_temp.act_as('1');
select lives_ok($$ select relay_admin_decide_channel_deletion(pg_temp.asked(), true, null) $$, 'approved');
reset role;
select is((select count(*)::int from private.conversations c where c.id = pg_temp.ch()), 0, 'the channel is gone');
select is((select count(*)::int from private.messages m where m.conversation_id = pg_temp.ch()), 0, 'with its posts');
select is((select count(*)::int from private.conversation_members m where m.conversation_id = pg_temp.ch()), 0, 'and followers');
select is(pg_temp.state(), 'approved', 'the record stays');
select ok(pg_temp.relay_text('2') like '%Book club%deleted%', 'the owner hears it');
select is((select count(*)::int from private.relay_audit a where a.action = 'channel_deleted'), 1, 'audited');
select is((select count(*)::int from private.channel_files_to_remove(100) f where f.path like '%' || pg_temp.ch() || '%'), 3, 'its photo and cover are swept');
select pg_temp.act_as('3');
select is(pg_temp.row_title(pg_temp.ch()), null, 'it left the follower''s chats');
select is(get_channel_page(pg_temp.ch()), null, 'no page either');
reset role;

-- The owner's account is gone while it waits -----------------------------------------------------------------------------
select pg_temp.act_as('4');
select request_channel_deletion('00000000-0000-0000-0000-0000000dc001', null);
reset role;
delete from auth.users where id = pg_temp.u('4');
select pg_temp.act_as('1');
select is((select count(*)::int from relay_admin_channel_deletions()), 1, 'it still waits');
select lives_ok($$ select relay_admin_decide_channel_deletion(pg_temp.asked(), true, null) $$, 'and can be decided');
reset role;
select is((select count(*)::int from private.conversations c where c.id = '00000000-0000-0000-0000-0000000dc001'), 0, 'deleted');

-- Not signed in ------------------------------------------------------------------------------------------------------------
select ok(not has_function_privilege('anon', 'public.request_channel_deletion(uuid, text)', 'execute'), 'anon cannot ask');
select ok(not has_function_privilege('anon', 'public.relay_admin_channel_deletions()', 'execute'), 'or list');
select ok(not has_function_privilege('authenticated', 'public.channel_files_to_remove(int)', 'execute'), 'the sweep is for the server');
select ok(not has_table_privilege('authenticated', 'private.channel_deletions', 'select'), 'nor the table');

select * from finish();
rollback;
