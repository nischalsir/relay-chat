begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;

select no_plan();

insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-0000000006a1', 'steps@example.com', now());

create function pg_temp.last_payload() returns jsonb language sql stable security definer as $$
  select m.media from private.messages m join private.relay_threads t on t.conversation_id = m.conversation_id
  where t.user_id = '00000000-0000-0000-0000-0000000006a1' order by m.seq desc limit 1
$$;
grant execute on function pg_temp.last_payload() to public;

select set_config('request.jwt.claims', '{"role":"service_role"}', true);
set local role service_role;

select lives_ok($$ select public.relay_ai_reply('00000000-0000-0000-0000-0000000006a1', 'Words only') $$,
  'a reply without steps still works');
reset role;
select is(pg_temp.last_payload() -> 'steps', '[]'::jsonb, 'and carries no steps');

set local role service_role;
select lives_ok($$ select public.relay_ai_reply('00000000-0000-0000-0000-0000000006a1', 'Start a channel like this',
  '[]'::jsonb, null, false,
  '[{"image":"guides/start-channel/1.png","caption":"Chats ⋯ → Channels"},{"image":"guides/start-channel/2.png","caption":"Start a channel"}]'::jsonb) $$,
  'a reply can carry steps');
reset role;
select is(jsonb_array_length(pg_temp.last_payload() -> 'steps'), 2, 'both steps are kept');
select is(pg_temp.last_payload() -> 'steps' -> 0 ->> 'image', 'guides/start-channel/1.png', 'in order');
select is(pg_temp.last_payload() ->> 'k', 'ai', 'it is still an AI reply');

set local role service_role;
select public.relay_ai_reply('00000000-0000-0000-0000-0000000006a1', 'Too many', '[]'::jsonb, null, false,
  (select jsonb_agg(jsonb_build_object('image', 'guides/x/' || i || '.png', 'caption', 'c')) from generate_series(1, 12) i));
reset role;
select is(jsonb_array_length(pg_temp.last_payload() -> 'steps'), 8, 'at most 8 steps');

set local role service_role;
select public.relay_ai_reply('00000000-0000-0000-0000-0000000006a1', 'Bad paths', '[]'::jsonb, null, false,
  '[{"image":"announcements/a.png","caption":"no"},{"image":"guides/../x.png","caption":"no"},{"image":"guides/ok/1.png","caption":"yes"}]'::jsonb);
reset role;
select is(pg_temp.last_payload() -> 'steps', '[{"image":"guides/ok/1.png","caption":"yes"}]'::jsonb,
  'only pictures from the guides folder are kept');

select is((select count(*)::int from pg_proc where proname = 'relay_ai_reply'), 1, 'one relay_ai_reply, no overloads');

select * from finish();
rollback;
