begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;

select no_plan();

-- Everyone here is friends with everyone (friends have their own test).
create function pg_temp.befriend_everyone() returns trigger language plpgsql as $$
begin
  insert into private.friends (a, b) select least(new.id, u.id), greatest(new.id, u.id) from auth.users u
    where u.id <> new.id and u.id::text like '00000000-0000-0000-0000-0000000000e%' on conflict do nothing;
  return null;
end $$;
create trigger befriend_everyone after insert on auth.users for each row execute function pg_temp.befriend_everyone();

insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-0000000000ea', 'ja@example.com', now()),
  ('00000000-0000-0000-0000-0000000000eb', 'jb@example.com', now()),
  ('00000000-0000-0000-0000-0000000000ec', 'jc@example.com', now()),
  ('00000000-0000-0000-0000-0000000000ed', 'jd@example.com', now()),
  ('00000000-0000-0000-0000-0000000000ee', 'je@example.com', now());
update profiles set username = 'join_' || right(id::text, 1), display_name = 'Person ' || upper(right(id::text, 1))
  where id::text ~ '^00000000-0000-0000-0000-0000000000e[a-e]$';
-- e is not a friend of anyone.
delete from private.friends where a = '00000000-0000-0000-0000-0000000000ee' or b = '00000000-0000-0000-0000-0000000000ee';

create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-0000000000e' || who)::uuid $$;
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object('sub', pg_temp.u(who), 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.g() returns uuid language sql immutable as $$ select '70000000-0000-0000-0000-0000000000e1'::uuid $$;
create function pg_temp.m(n int) returns uuid language sql immutable as $$ select ('71000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
-- A phone with keys, at a level.
create function pg_temp.phone(who text, device int, lvl int) returns void language sql as $$
  insert into private.e2e_devices (user_id, device_id, registration_id, identity_key, signed_prekey_id, signed_prekey,
    signed_prekey_signature, kyber_prekey_id, kyber_prekey, kyber_prekey_signature, level)
  values (pg_temp.u(who), device, 1, repeat('k', 44), 1, repeat('s', 44), repeat('g', 88), 1, repeat('q', 1100), repeat('g', 88), lvl)
$$;
-- a owns everything, b and c pay, d is another admin, e is no friend.
select pg_temp.phone(w, 1, 9) from unnest(array['a','b','c','d']) w;
insert into private.star_wallets (user_id, balance, bonus_balance) values
  (pg_temp.u('a'), 0, 0), (pg_temp.u('b'), 100, 30), (pg_temp.u('c'), 10, 0), (pg_temp.u('d'), 500, 0);
create function pg_temp.ch() returns uuid language sql immutable as $$ select '70000000-0000-0000-0000-0000000000c1'::uuid $$;
create function pg_temp.tx(n int) returns uuid language sql immutable as $$ select ('72000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
create function pg_temp.bal(who text) returns text language sql stable security definer as $$
  select w.balance || '/' || w.bonus_balance from private.star_wallets w where w.user_id = pg_temp.u(who)
$$;
create function pg_temp.isin(chat uuid, who text) returns boolean language sql stable security definer as $$
  select private.is_active_member(chat, pg_temp.u(who))
$$;
-- The 2-second pause between payments, passed.
create function pg_temp.later() returns void language sql security definer as $$
  update private.star_wallets set last_debit_at = now() - interval '1 minute' where last_debit_at is not null
$$;
grant execute on all functions in schema pg_temp to public;
insert into private.conversations (id, type, title, created_by, last_message_at) values (pg_temp.ch(), 'channel', 'Paid news', pg_temp.u('a'), now());
insert into private.conversation_members (conversation_id, user_id, accepted, admin) values
  (pg_temp.ch(), pg_temp.u('a'), true, true), (pg_temp.ch(), pg_temp.u('d'), true, true);

-- Setting a price ------------------------------------------------------------------------------------------------------
select pg_temp.act_as('d');
select throws_ok($$ select set_join_stars(pg_temp.ch(), 50) $$, 'P0001', 'not_owner', 'another admin cannot set it');
reset role;
select pg_temp.act_as('a');
select throws_ok($$ select set_join_stars(pg_temp.ch(), -1) $$, 'P0001', 'invalid_amount', 'not below zero');
select throws_ok($$ select set_join_stars(pg_temp.ch(), 10001) $$, 'P0001', 'invalid_amount', 'not over 10,000');
select throws_ok($$ select set_join_stars(gen_random_uuid(), 5) $$, 'P0001', 'not_found', 'an unknown chat');
select lives_ok($$ select set_join_stars(pg_temp.ch(), 50) $$, 'the owner sets 50');
select send_message(pg_temp.m(1), pg_temp.ch(), 'Secret pinned post');
select pin_message(pg_temp.ch(), pg_temp.m(1));
select is((get_channel_page(pg_temp.ch()) ->> 'join_stars')::int, 50, 'the page has it');
select is((get_channel_page(pg_temp.ch()) ->> 'price')::int, 0, 'the owner pays nothing');
reset role;

-- A paid channel ---------------------------------------------------------------------------------------------------------
select pg_temp.act_as('b');
select is((get_channel_page(pg_temp.ch()) ->> 'price')::int, 50, 'others see the price');
select ok(get_channel_page(pg_temp.ch()) -> 'announcement' = 'null'::jsonb, 'but not the pinned post');
select is((select s.price from search_channels_v3('Paid news') s where s.id = pg_temp.ch()), 50, 'search shows it');
select throws_ok($$ select follow_channel(pg_temp.ch()) $$, 'P0001', 'stars_needed', 'following for free is refused');
select throws_ok($$ select join_with_stars(pg_temp.ch(), 20, pg_temp.tx(1)) $$, 'P0001', 'price_changed', 'an old price is refused');
select is(pg_temp.bal('b'), '100/30', 'and takes nothing');
select is((join_with_stars(pg_temp.ch(), 50, pg_temp.tx(1)) ->> 'balance')::int, 50, 'b pays 50');
select is((join_with_stars(pg_temp.ch(), 50, pg_temp.tx(1)) ->> 'balance')::int, 50, 'a retry pays nothing more');
select is((join_with_stars(pg_temp.ch(), 50, pg_temp.tx(2)) ->> 'balance')::int, 50, 'nor does another tap');
select ok(get_channel_page(pg_temp.ch()) -> 'announcement' <> 'null'::jsonb, 'now the pinned post shows');
reset role;
select is(pg_temp.bal('b'), '50/0', 'bonus Stars went first');
select is(pg_temp.bal('a'), '50/30', 'and stay bonus Stars for the owner');
select ok(pg_temp.isin(pg_temp.ch(), 'b'), 'b is in');
select is((select string_agg(t.kind || t.delta, ',' order by t.delta) from private.star_transactions t where t.ref_id =
  (select p.id from private.join_payments p where p.conversation_id = pg_temp.ch() and p.user_id = pg_temp.u('b'))), 'join_paid-50,join_earned50', 'both wallets list it');
select pg_temp.later();
select pg_temp.act_as('b');
select unfollow_channel(pg_temp.ch());
select is((get_channel_page(pg_temp.ch()) ->> 'price')::int, 0, 'coming back is free');
select lives_ok($$ select follow_channel(pg_temp.ch()) $$, 'with the old button too');
reset role;
select pg_temp.act_as('c');
select throws_ok($$ select join_with_stars(pg_temp.ch(), 50, pg_temp.tx(3)) $$, 'P0001', 'insufficient_stars', 'too few Stars');
reset role;
select ok(not pg_temp.isin(pg_temp.ch(), 'c'), 'and c stays out');
insert into private.deactivations (user_id, purge_at, held) values (pg_temp.u('a'), now() + interval '15 days', '{}');
update private.star_wallets set balance = 60 where user_id = pg_temp.u('c');
select pg_temp.act_as('c');
select throws_ok($$ select join_with_stars(pg_temp.ch(), 50, pg_temp.tx(3)) $$, 'P0001', 'owner_away', 'not while the owner is deactivated');
reset role;
delete from private.deactivations where user_id = pg_temp.u('a');
insert into private.channel_deletions (channel_id, title, requested_by) values (pg_temp.ch(), 'Paid news', pg_temp.u('a'));
select pg_temp.act_as('c');
select throws_ok($$ select join_with_stars(pg_temp.ch(), 50, pg_temp.tx(3)) $$, 'P0001', 'channel_deleted', 'not while it waits to be deleted');
reset role;
select pg_temp.act_as('a');
select throws_ok($$ select set_join_stars(pg_temp.ch(), 5) $$, 'P0001', 'channel_deleted', 'nor can the price change');
reset role;
insert into private.relay_admins (user_id, role, sections) values (pg_temp.u('d'), 'admin', array['channels']);
select pg_temp.act_as('d');
select is((select paid from relay_admin_channel_deletions() where title = 'Paid news'), 1, 'the Relay admin sees who paid');
reset role;
delete from private.channel_deletions where channel_id = pg_temp.ch();
update private.star_wallets set balance = 10 where user_id = pg_temp.u('c');

-- A paid group: invites ----------------------------------------------------------------------------------------------------
select pg_temp.act_as('a');
select create_group(pg_temp.g(), 'Paid group', array[pg_temp.u('d')]);
select set_group_admin(pg_temp.g(), pg_temp.u('d'), true);
select is((get_join_settings(pg_temp.g()) ->> 'owner')::boolean, true, 'whoever made the group owns it');
select lives_ok($$ select set_join_stars(pg_temp.g(), 20) $$, 'and sets 20');
reset role;
select pg_temp.later();
select pg_temp.act_as('d');
select is((get_join_settings(pg_temp.g()) ->> 'owner')::boolean, false, 'another admin does not own it');
select throws_ok($$ select set_join_stars(pg_temp.g(), 1) $$, 'P0001', 'not_owner', 'or set the price');
select throws_ok($$ select add_group_members(pg_temp.g(), array[pg_temp.u('e')]) $$, 'P0001', 'not_friends', 'only friends can be invited');
select lives_ok($$ select add_group_members(pg_temp.g(), array[pg_temp.u('b'), pg_temp.u('c')]) $$, 'an admin adds two people');
select is(jsonb_array_length(get_join_settings(pg_temp.g()) -> 'invites'), 2, 'both wait');
reset role;
select ok(not pg_temp.isin(pg_temp.g(), 'b') and not pg_temp.isin(pg_temp.g(), 'c'), 'neither is in');
select is((select count(*)::int from realtime.messages r where r.payload ->> 'conversation_id' = pg_temp.g()::text and r.payload -> 'change_seq' = 'null'::jsonb), 0, 'no empty change is sent');
select pg_temp.act_as('b');
select is((select title || '/' || price || '/' || members || '/' || invited_by from my_group_invites()), 'Paid group/20/2/Person D', 'b sees the invite');
select throws_ok($$ select get_join_settings(pg_temp.g()) $$, 'P0001', 'not_found', 'but not the group');
select is((join_with_stars(pg_temp.g(), 20, pg_temp.tx(10)) ->> 'balance')::int, 30, 'b pays 20');
select is((select count(*)::int from my_group_invites()), 0, 'the invite is used');
select is((get_join_settings(pg_temp.g()) -> 'invites')::text, '[]', 'a member who is no admin sees no invites');
reset role;
select ok(pg_temp.isin(pg_temp.g(), 'b'), 'and is in');
select is(pg_temp.bal('a'), '70/30', 'the owner has 20 more');
select pg_temp.act_as('e');
select throws_ok($$ select join_with_stars(pg_temp.g(), 20, pg_temp.tx(11)) $$, 'P0001', 'not_found', 'no invite, no way in');
select throws_ok($$ select remove_group_invite(pg_temp.g(), pg_temp.u('c')) $$, 'P0001', 'not_found', 'nor touching others'' invites');
reset role;
select pg_temp.act_as('c');
select lives_ok($$ select remove_group_invite(pg_temp.g(), null) $$, 'c declines');
select throws_ok($$ select join_with_stars(pg_temp.g(), 20, pg_temp.tx(12)) $$, 'P0001', 'not_found', 'and cannot join after');
reset role;

-- Removed within a day: the Stars go back -------------------------------------------------------------------------------------
update private.star_wallets set balance = 5, bonus_balance = 0 where user_id = pg_temp.u('a');
select pg_temp.act_as('d');
select throws_ok($$ select remove_group_member(pg_temp.g(), pg_temp.u('b')) $$, 'P0001', 'refund_short', 'not if the owner cannot give them back');
reset role;
select ok(pg_temp.isin(pg_temp.g(), 'b'), 'b is still in');
update private.star_wallets set balance = 70 where user_id = pg_temp.u('a');
select pg_temp.act_as('d');
select lives_ok($$ select remove_group_member(pg_temp.g(), pg_temp.u('b')) $$, 'removed');
reset role;
select is(pg_temp.bal('b') || ' ' || pg_temp.bal('a'), '50/0 50/0', 'b has the 20 back, from the owner');
select pg_temp.later();
select pg_temp.act_as('d');
select add_group_members(pg_temp.g(), array[pg_temp.u('b')]);
reset role;
select pg_temp.act_as('b');
select is((select price from my_group_invites()), 20, 'refunded, so the price is back');
select join_with_stars(pg_temp.g(), 20, pg_temp.tx(13));
reset role;
update private.join_payments set created_at = now() - interval '25 hours' where conversation_id = pg_temp.g();
select pg_temp.later();
select pg_temp.act_as('d');
select remove_group_member(pg_temp.g(), pg_temp.u('b'));
reset role;
select is(pg_temp.bal('b'), '30/0', 'after a day nothing goes back');
select pg_temp.act_as('d');
select add_group_members(pg_temp.g(), array[pg_temp.u('b')]);
reset role;
select ok(pg_temp.isin(pg_temp.g(), 'b'), 'and whoever paid comes back straight in');

-- The owner spent what came in and has only bonus Stars left: a refund can't leave more bonus than Stars.
update private.join_payments set created_at = now(), refunded_at = null, stars = 20, bonus_stars = 0
  where id = (select p.id from private.join_payments p where p.conversation_id = pg_temp.g() and p.user_id = pg_temp.u('b') and p.refunded_at is null);
update private.star_wallets set balance = 30, bonus_balance = 30 where user_id = pg_temp.u('a');
select pg_temp.act_as('d');
select lives_ok($$ select remove_group_member(pg_temp.g(), pg_temp.u('b')) $$, 'removed again');
reset role;
select is(pg_temp.bal('a'), '10/10', 'bonus Stars never outnumber Stars');

-- Free again, full, and no owner -------------------------------------------------------------------------------------------------
select pg_temp.act_as('d');
select add_group_members(pg_temp.g(), array[pg_temp.u('c')]);
reset role;
select pg_temp.act_as('a');
select set_join_stars(pg_temp.g(), 0);
reset role;
select pg_temp.act_as('c');
select is((join_with_stars(pg_temp.g(), 0, pg_temp.tx(14)) ->> 'paid')::int, 0, 'made free: the invite costs nothing');
reset role;
update private.star_wallets set balance = 100 where user_id = pg_temp.u('c');
delete from private.conversation_members where conversation_id = pg_temp.ch() and user_id = pg_temp.u('a');
select pg_temp.act_as('c');
select is((get_channel_page(pg_temp.ch()) ->> 'price')::int, 0, 'the owner left: joining is free');
select lives_ok($$ select follow_channel(pg_temp.ch()) $$, 'so following works');
reset role;

-- Not signed in -------------------------------------------------------------------------------------------------------------------
select ok(not has_function_privilege('anon', 'public.join_with_stars(uuid, int, uuid)', 'execute'), 'anon cannot join');
select ok(not has_table_privilege('authenticated', 'private.join_payments', 'select'), 'payments are private');
select ok(not has_table_privilege('authenticated', 'private.group_invites', 'select'), 'so are invites');
select ok(not has_function_privilege('authenticated', 'private.move_join_stars(uuid, uuid, uuid, int, uuid)', 'execute'), 'and moving Stars');

select * from finish();
rollback;
