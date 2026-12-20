begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;
set constraints all immediate;

select no_plan();

insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-0000000009e1', 'ea@example.com', now()),  -- runs the channel
  ('00000000-0000-0000-0000-0000000009e2', 'eb@example.com', now()),  -- follower
  ('00000000-0000-0000-0000-0000000009e3', 'ec@example.com', now());  -- nobody
update profiles set username = 'reop_' || right(id::text, 1), display_name = 'Reop ' || right(id::text, 1)
  where id::text like '00000000-0000-0000-0000-0000000009e_';

create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-0000000009e' || who)::uuid $$;
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object('sub', pg_temp.u(who), 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.channel() returns uuid language sql immutable as $$ select '00000000-0000-0000-0000-0000000009ef'::uuid $$;
create function pg_temp.listed() returns boolean language sql stable as $$
  select exists (select 1 from public.get_inbox_v2() i where to_jsonb(i) ->> 'id' = pg_temp.channel()::text
    or to_jsonb(i) ->> 'conversation_id' = pg_temp.channel()::text)
$$;
create function pg_temp.member(who text) returns jsonb language sql stable security definer as $$
  select jsonb_build_object('admin', m.admin, 'left', m.left_seq is not null, 'joined', m.joined_at)
    from private.conversation_members m where m.conversation_id = pg_temp.channel() and m.user_id = pg_temp.u(who)
$$;
create function pg_temp.payments() returns integer language sql stable security definer as $$
  select count(*)::int from private.join_payments p where p.conversation_id = pg_temp.channel()
$$;
grant execute on function pg_temp.u(text), pg_temp.act_as(text), pg_temp.channel(), pg_temp.listed(), pg_temp.member(text), pg_temp.payments() to public;

insert into private.conversations (id, type, title, created_by) values (pg_temp.channel(), 'channel', 'Reopen me', pg_temp.u('1'));
insert into private.conversation_members (conversation_id, user_id, accepted, admin, joined_at) values
  (pg_temp.channel(), pg_temp.u('1'), true, true, now() - interval '2 days'),
  (pg_temp.channel(), pg_temp.u('2'), true, false, now() - interval '1 day');
create temp table before_owner as select pg_temp.member('1') as row;
grant select on before_owner to public;

-- The owner deletes the empty channel from the chat list, then opens it from the switcher.
select pg_temp.act_as('1');
select ok(pg_temp.listed(), 'the channel starts in its owner''s list');
select public.clear_chat(pg_temp.channel(), true);
select ok(not pg_temp.listed(), 'deleting the chat takes it out of the list');
select lives_ok($$ select public.follow_channel(pg_temp.channel()) $$, 'opening it again works');
select ok(pg_temp.listed(), 'and the channel is back in the list');
select is(pg_temp.member('1'), (select row from before_owner), 'the owner is still an admin, in since the same day');

-- A follower of a paid channel gets it back without paying.
select lives_ok($$ select public.set_join_stars(pg_temp.channel(), 5) $$, 'the owner sets a price');
select pg_temp.act_as('2');
select public.clear_chat(pg_temp.channel(), true);
select ok(not pg_temp.listed(), 'the follower deleted it from their list');
select lives_ok($$ select public.follow_channel(pg_temp.channel()) $$, 'someone already in is not asked for Stars');
select ok(pg_temp.listed(), 'the follower has it back');
select is(pg_temp.payments(), 0, 'and paid nothing');

-- Someone who isn't in still has to pay.
select pg_temp.act_as('3');
select throws_ok($$ select public.follow_channel(pg_temp.channel()) $$, 'P0001', 'stars_needed', 'a newcomer still has to pay');
select ok(not pg_temp.listed(), 'and is not in');

select * from finish();
rollback;
