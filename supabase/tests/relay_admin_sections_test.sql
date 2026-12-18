begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;
set constraints all immediate;

select no_plan();

insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-0000000009a1', 'sa@example.com', now()),  -- owner
  ('00000000-0000-0000-0000-0000000009a2', 'sb@example.com', now()),  -- admin
  ('00000000-0000-0000-0000-0000000009a3', 'sc@example.com', now());  -- nobody
update profiles set username = 'sect_' || right(id::text, 1), display_name = 'Sections ' || right(id::text, 1)
  where id::text like '00000000-0000-0000-0000-0000000009a_';

create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-0000000009a' || who)::uuid $$;
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object('sub', pg_temp.u(who), 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.keys() returns text[] language sql stable security definer as $$ select private.admin_section_keys() $$;
create function pg_temp.channel_request(who text) returns uuid language sql stable security definer as $$
  select r.id from private.channel_requests r where r.user_id = pg_temp.u(who) order by r.created_at desc limit 1
$$;
grant execute on function pg_temp.u(text), pg_temp.act_as(text), pg_temp.keys(), pg_temp.channel_request(text) to public;

insert into private.relay_admins (user_id, role) values (pg_temp.u('1'), 'owner'), (pg_temp.u('2'), 'admin');

-- One call per section, run as whoever is acting.
create function pg_temp.call(section text) returns void language plpgsql as $$
begin
  case section
    when 'stars' then perform admin_star_topups('pending');
    when 'verification' then perform relay_admin_verifications(null);
    when 'inbox' then perform relay_admin_inbox('waiting');
    when 'tickets' then perform relay_admin_tickets(null);
    when 'channels' then perform relay_admin_channel_requests('pending');
    when 'announcements' then perform relay_admin_announcements();
    when 'festivals' then perform relay_admin_occasions();
    when 'packs' then perform relay_admin_packs();
    when 'faq' then perform relay_admin_faq();
    when 'settings' then perform relay_admin_settings();
  end case;
end $$;
grant execute on function pg_temp.call(text) to public;

-- Existing admins keep everything ---------------------------------------------------------------------------
select ok(private.relay_admin_can(pg_temp.u('2'), 'inbox'), 'an admin with no list can use every section');
select ok(not private.relay_admin_can(pg_temp.u('3'), 'inbox'), 'someone who is not an admin can use none');
select pg_temp.act_as('2');
select lives_ok(format($$ select pg_temp.call(%L) $$, s), 'admin, no list: ' || s)
  from unnest(pg_temp.keys()) s;
reset role;

-- Only owners choose sections ----------------------------------------------------------------------------------
select pg_temp.act_as('2');
select throws_ok($$ select relay_admin_set_sections('sect_2', '{inbox}') $$, 'P0001', 'not_admin', 'an admin cannot change sections');
reset role;
select pg_temp.act_as('1');
select throws_ok($$ select relay_admin_set_sections('sect_2', '{inbox,bogus}') $$, 'P0001', 'invalid_input', 'unknown sections are refused');
select throws_ok($$ select relay_admin_set_sections('sect_1', '{inbox}') $$, 'P0001', 'invalid_role', 'owners always have everything');
select throws_ok($$ select relay_admin_set_sections('sect_3', '{inbox}') $$, 'P0001', 'invalid_role', 'only admins get sections');
select lives_ok($$ select relay_admin_set_sections('sect_2', '{inbox}') $$, 'an owner gives Inbox only');
reset role;

-- The server refuses the rest ------------------------------------------------------------------------------------
select pg_temp.act_as('2');
select lives_ok($$ select pg_temp.call('inbox') $$, 'inbox allowed');
select throws_ok(format($$ select pg_temp.call(%L) $$, s), 'P0001', 'no_section', 'refused: ' || s)
  from unnest(pg_temp.keys()) s where s <> 'inbox';
select throws_ok($$ select relay_admin_save_settings('{"fee": 1}') $$, 'P0001', 'no_section', 'writes are refused too');
select is(relay_admin_overview() -> 'sections', '["inbox"]'::jsonb, 'overview says which sections');
select ok(relay_admin_overview() -> 'waiting' <> 'null'::jsonb, 'inbox count shown');
select is(relay_admin_overview() -> 'openTickets', 'null'::jsonb, 'tickets count hidden');
select is(relay_admin_overview() -> 'pending', 'null'::jsonb, 'verification count hidden');
select is(relay_admin_overview() -> 'starRequests', 'null'::jsonb, 'stars count hidden');
select is(relay_admin_overview() -> 'channelRequests', 'null'::jsonb, 'channels count hidden');
select lives_ok($$ select relay_admin_admins() $$, 'any admin sees the team');
select is((select x -> 'sections' from jsonb_array_elements(relay_admin_admins()) x where x ->> 'username' = 'sect_2'),
  '["inbox"]'::jsonb, 'the team list shows sections');
reset role;
select pg_temp.act_as('3');
select throws_ok($$ select relay_admin_overview() $$, 'P0001', 'not_admin', 'not an admin: no overview');
reset role;

-- Nothing ticked: Home only -------------------------------------------------------------------------------------
select pg_temp.act_as('1');
select lives_ok($$ select relay_admin_set_sections('sect_2', '{}') $$, 'an owner can untick everything');
reset role;
select pg_temp.act_as('2');
select lives_ok($$ select relay_admin_overview() $$, 'still opens admin mode');
select is(relay_admin_overview() -> 'sections', '[]'::jsonb, 'with no sections');
select throws_ok($$ select pg_temp.call('inbox') $$, 'P0001', 'no_section', 'and no inbox');
reset role;

-- An owner with a list stored still has everything -------------------------------------------------------------
update private.relay_admins set sections = '{inbox}' where user_id = pg_temp.u('1');
select pg_temp.act_as('1');
select lives_ok(format($$ select pg_temp.call(%L) $$, s), 'owner: ' || s) from unnest(pg_temp.keys()) s;
select is(jsonb_array_length(relay_admin_overview() -> 'sections'), 10, 'owner overview lists all ten');
select ok(relay_admin_overview() -> 'starRequests' <> 'null'::jsonb, 'owner sees star requests');
select ok(relay_admin_overview() -> 'channelRequests' <> 'null'::jsonb, 'owner sees channel requests');

-- Back to everything -------------------------------------------------------------------------------------------
select lives_ok($$ select relay_admin_set_sections('sect_2', null) $$, 'null gives everything back');
select is((select x -> 'sections' from jsonb_array_elements(relay_admin_admins()) x where x ->> 'username' = 'sect_2'),
  'null'::jsonb, 'shown as everything');
reset role;
select pg_temp.act_as('2');
select lives_ok(format($$ select pg_temp.call(%L) $$, s), 'admin again: ' || s) from unnest(pg_temp.keys()) s;
reset role;

-- My channels ----------------------------------------------------------------------------------------------------
select pg_temp.act_as('3');
select is((select count(*)::int from my_channels()), 0, 'no channel: none listed');
reset role;
insert into storage.objects (bucket_id, name, owner_id, metadata) values ('relay-ids',
  pg_temp.u('3')::text || '/11111111-1111-1111-1111-111111111111.webp', pg_temp.u('3')::text,
  '{"mimetype": "image/webp", "size": 1000}');
select pg_temp.act_as('3');
select apply_channel_v2('Book club', 'club', 'Books every month, meetups and short reviews.',
  'Our club outgrew a group chat and needs one place for news.', null, 'Test Person', 'passport',
  pg_temp.u('3')::text || '/11111111-1111-1111-1111-111111111111.webp', null);
reset role;
select pg_temp.act_as('1');
select relay_admin_decide_channel(pg_temp.channel_request('3'), true, null);
reset role;
select pg_temp.act_as('3');
select is((select title from my_channels()), 'Book club', 'my channel is listed');
select ok((select followers from my_channels()) >= 1, 'with its followers');
reset role;
select pg_temp.act_as('2');
select is((select count(*)::int from my_channels()), 0, 'someone else''s channel is not mine');
reset role;

select * from finish();
rollback;
