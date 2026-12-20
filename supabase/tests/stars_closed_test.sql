begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;
set constraints all immediate;
select no_plan();

insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-000000000a11', 'ga@example.com', now() - interval '30 days'),
  ('00000000-0000-0000-0000-000000000a12', 'gb@example.com', now());
update profiles set username = 'closed_' || right(id::text, 1), display_name = 'Closed ' || right(id::text, 1),
  created_at = case when id::text like '%1' then now() - interval '30 days' else now() end where id::text like '00000000-0000-0000-0000-000000000a1_';
create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-000000000a1' || who)::uuid $$;
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object('sub', pg_temp.u(who), 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.said(who text) returns text language sql stable security definer as $$
  select m.text from private.messages m join private.relay_threads t on t.conversation_id = m.conversation_id
   where t.user_id = pg_temp.u(who) and m.sender_id = private.relay_id() order by m.seq desc limit 1 $$;
create function pg_temp.ask(who text, words text) returns text language plpgsql security definer as $$
begin perform private.relay_answer_shortcuts(pg_temp.u(who), words); return pg_temp.said(who); end $$;
create function pg_temp.days(who text) returns numeric language sql stable security definer as $$
  select round(extract(epoch from p.verified_until - now()) / 86400.0) from public.profiles p where p.id = pg_temp.u(who) $$;
create function pg_temp.stars() returns bigint language sql stable security definer as $$
  select coalesce(sum(w.balance), 0)::bigint from private.star_wallets w where w.user_id in (pg_temp.u('1'), pg_temp.u('2')) $$;
create function pg_temp.opens(who text) returns text language sql stable security definer as $$
  select m.media::jsonb ->> 'open' from private.messages m join private.relay_threads t on t.conversation_id = m.conversation_id
   where t.user_id = pg_temp.u(who) and m.sender_id = private.relay_id() order by m.seq desc limit 1 $$;
grant execute on all functions in schema pg_temp to public;

select pg_temp.act_as('1');
select throws_ok($$ select public.start_star_topup('p50') $$, 'P0001', 'stars_closed', 'Stars can''t be bought');
select throws_ok($$ select public.request_star_withdrawal(100, 'x', null, gen_random_uuid()) $$, 'P0001', 'stars_closed', 'or withdrawn');
select throws_ok($$ select public.send_star_gift_v2(pg_temp.u('2'), 'rose', 1, null, null, gen_random_uuid()) $$, 'P0001', 'stars_closed', 'gifts can''t be sent');
select throws_ok($$ select public.send_star_gift(pg_temp.u('2'), 'rose', null, null, gen_random_uuid()) $$, 'P0001', 'stars_closed', 'nor the old kind');
select throws_ok($$ select public.buy_verified_with_stars(1, gen_random_uuid()) $$, 'P0001', 'stars_closed', 'Verified isn''t sold');
select throws_ok($$ select public.set_join_stars(gen_random_uuid(), 5) $$, 'P0001', 'stars_closed', 'no prices on chats');
select throws_ok($$ select public.join_with_stars(gen_random_uuid(), 5, gen_random_uuid()) $$, 'P0001', 'stars_closed', 'and nobody pays to join');
select throws_ok($$ select public.admin_grant_stars('closed_2', 5, 'x') $$, 'P0001', 'stars_closed', 'admins can''t hand Stars out');
select lives_ok($$ select public.wallet_summary() $$, 'an older app''s wallet still opens');

select pg_temp.act_as('2');
select lives_ok($$ select public.claim_referral('closed_1') $$, 'a new friend joins with an invite');
select is(pg_temp.days('2'), 3::numeric, 'the friend gets 3 days of Verified');
select is(pg_temp.days('1'), 3::numeric, 'so does the one who invited');
select is(pg_temp.stars(), 0::bigint, 'and no Stars');
select alike(pg_temp.said('1'), '%3 days of Relay Verified%', 'Relay says so');
select throws_ok($$ select public.claim_referral('closed_1') $$, 'P0001', 'already_claimed', 'only once');
reset role;

select alike(pg_temp.ask('1', 'Get verified'), '%Invite a friend%Settings → Free Verified%', 'how to get Verified');
select is(pg_temp.opens('1'), 'free_verified', 'with a button to the ads page');
select alike(pg_temp.ask('1', 'buy stars'), '%no longer part of Relay%', 'Stars are gone');
select alike(pg_temp.ask('1', 'withdraw'), '%no longer part of Relay%', 'so is eSewa');
select alike(pg_temp.ask('1', 'send gift'), '%no longer part of Relay%', 'and gifts');
select alike(pg_temp.ask('1', 'Invite friends'), '%/u/closed_1?ref=closed_1%', 'the invite link');
select unalike(pg_temp.ask('1', 'menu'), '%Star%', 'the menu doesn''t mention Stars');
select is(pg_temp.opens('1'), null, 'and has no button of its own');
select lives_ok($$ select private.relay_start_paid_verification_plan(pg_temp.u('1'), 3) $$, 'an older app''s plan button');
select alike(pg_temp.said('1'), '%Invite a friend%isn''t available yet%', 'gets the new answer, without ads while they are off');

-- Relay only tells people to watch ads while ads are on.
update private.ad_settings set ads_enabled = false, rewarded_verified_enabled = true;
select unalike(pg_temp.ask('1', 'get verified'), '%Watch short ads%', 'ads off: nobody is told to watch ads');
select is(pg_temp.opens('1'), 'free_verified', 'the button to the page stays');
update private.ad_settings set ads_enabled = true, rewarded_verified_enabled = false;
select unalike(pg_temp.ask('1', 'get verified'), '%Watch short ads%', 'ads for Verified off: the same');
update private.ad_settings set rewarded_verified_enabled = true;
select alike(pg_temp.ask('1', 'get verified'), '%Watch short ads%', 'ads on: watching is offered');

select set_config('request.jwt.claims', '{"role":"service_role"}', true);
select lives_ok($$ select public.relay_ai_reply(pg_temp.u('1'), 'Open Settings → Free Verified and watch short ads.') $$, 'Relay AI explains Verified');
select is(pg_temp.opens('1'), 'free_verified', 'and its answer has the button too');
select public.relay_ai_reply(pg_temp.u('1'), 'You can change it in Settings → Privacy.');
select is(pg_temp.opens('1'), null, 'other answers have none');
select is((select count(*)::int from private.messages m where m.media::jsonb ? 'qr'), 0, 'no answer carries a payment QR code');
select ok(not (public.relay_ai_facts(pg_temp.u('1'))::text ~* 'star|esewa|npr'), 'Relay AI hears nothing about Stars');
select is((public.relay_ai_facts(pg_temp.u('1')) ->> 'inviteRewardDays')::int, 3, 'and knows the invite reward');
select is(public.relay_ai_facts(pg_temp.u('1')) ->> 'adsOpen', 'true', 'and that ads are on');
update private.ad_settings set ads_enabled = false;
select is(public.relay_ai_facts(pg_temp.u('1')) ->> 'adsOpen', 'false', 'or off');
select is((select count(*)::int from private.relay_faq f where f.answer ~* '★|esewa|star gift'), 0, 'the help answers are clean');
select is((select count(*)::int from private.conversations where join_stars > 0), 0, 'every chat is free to join');

select ok(not private.relay_shortcut(w), '"' || w || '" is answered by Relay AI')
  from unnest(array['app lock', 'chat backup', 'change password', 'delete account', 'my stars', 'buy stars', '1 year plan', 'free trial']) w;
select ok(private.relay_shortcut(w), '"' || w || '" does its job straight away')
  from unnest(array['menu', 'new chat', 'invite friends', 'get verified', 'verification status', 'check update', 'my tickets',
    'talk to a person', 'report a problem', 'send feedback']) w;

select * from finish();
rollback;
