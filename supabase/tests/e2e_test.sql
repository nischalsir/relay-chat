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
  ('00000000-0000-0000-0000-00000000000a', 'ea@example.com', now()),
  ('00000000-0000-0000-0000-00000000000b', 'eb@example.com', now()),
  ('00000000-0000-0000-0000-00000000000c', 'ec@example.com', now());
update profiles set username = 'e2e_' || right(id::text, 1), display_name = 'User ' || right(id::text, 1)
  where id::text ~ '^00000000-0000-0000-0000-00000000000[abc]$';
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object(
    'sub', '00000000-0000-0000-0000-00000000000' || who, 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-00000000000' || who)::uuid $$;
create function pg_temp.m(n int) returns uuid language sql immutable as $$ select ('92000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
grant execute on function pg_temp.act_as(text), pg_temp.u(text), pg_temp.m(int) to public;
create temp table chat (id uuid);
grant all on chat to public;
create function pg_temp.c() returns uuid language sql stable as $$ select id from chat limit 1 $$;
grant execute on function pg_temp.c() to public;

select pg_temp.act_as('a');
insert into chat select open_direct_conversation(pg_temp.u('b'));
reset role;
create function pg_temp.reg() returns int language sql as $$
  select e2e_register(1234, repeat('I', 44), 1, repeat('S', 44), repeat('G', 88), 1, repeat('K', 2092), repeat('G', 88)) $$;
grant execute on function pg_temp.reg() to public;
create function pg_temp.env(who text, dev int, body text default 'x') returns jsonb language sql immutable as $$
  select jsonb_build_object('user', pg_temp.u(who), 'device', dev, 'kind', 3, 'body', body) $$;
grant execute on function pg_temp.env(text, int, text) to public;

-- Keys ------------------------------------------------------------------------------------------------
select pg_temp.act_as('a');
select is(pg_temp.reg(), 1, 'the first phone is 1');
select is(pg_temp.reg(), 2, 'the second phone is 2');
select throws_ok($$ select e2e_register(1, 'short', 1, repeat('S', 44), repeat('G', 88), 1, repeat('K', 2092), repeat('G', 88)) $$,
  '23514', null, 'a key must look like a key');
select lives_ok($$ select e2e_upload(1, ('[{"id": 1, "key": "' || repeat('E', 44) || '"}, {"id": 2, "key": "' || repeat('E', 44) || '"}]')::jsonb,
  ('[{"id": 7, "key": "' || repeat('Q', 2092) || '", "signature": "' || repeat('G', 88) || '"}]')::jsonb) $$, 'one-time keys are uploaded');
select is((select ec || ':' || kyber from e2e_counts(1)), '2:1', 'and counted');
select throws_ok($$ select e2e_counts(9) $$, 'P0001', 'unknown_device', 'only my own phones');
reset role;
select pg_temp.act_as('b');
select is(pg_temp.reg(), 1, 'b has a phone too');
reset role;
select pg_temp.act_as('c');
select throws_ok($$ select * from e2e_claim(pg_temp.u('a')) $$, 'P0001', 'not_found', 'a stranger gets no keys');
select is((select count(*)::int from e2e_devices_of(array[pg_temp.u('a')])), 0, 'or the list of phones');
reset role;
select pg_temp.act_as('a');
insert into chat select open_direct_conversation(pg_temp.u('b'));
reset role;
select pg_temp.act_as('b');
select is((select count(*)::int from e2e_devices_of(array[pg_temp.u('a')])), 2, 'b sees both phones of a');
select is((select prekey_id || ':' || kyber_prekey_id from e2e_claim(pg_temp.u('a'), array[1])), '1:7', 'a one-time key of each kind');
select is((select prekey_id || ':' || kyber_prekey_id from e2e_claim(pg_temp.u('a'), array[1])), '2:1', 'then the next, then the last-resort Kyber key');
select is((select coalesce(prekey_id::text, 'none') from e2e_claim(pg_temp.u('a'), array[1])), 'none', 'without one-time keys a session still starts');
select is((select count(*)::int from e2e_claim(pg_temp.u('a'))), 2, 'all phones at once');
reset role;

-- Sending -------------------------------------------------------------------------------------------------
select pg_temp.act_as('b');
select throws_ok(format('select send_encrypted(%L, %L, 1, %L)', pg_temp.m(1), pg_temp.c(), jsonb_build_array(pg_temp.env('a', 1))),
  'P0001', 'devices_changed', 'every phone must get an envelope');
select throws_ok(format('select send_encrypted(%L, %L, 5, %L)', pg_temp.m(1), pg_temp.c(), jsonb_build_array(pg_temp.env('a', 1))),
  'P0001', 'unknown_device', 'from one of my own phones');
select is((select type from send_encrypted(pg_temp.m(1), pg_temp.c(), 1, jsonb_build_array(pg_temp.env('a', 1, 'for-a1'), pg_temp.env('a', 2, 'for-a2')))),
  'encrypted', 'sent to both phones of a');
select is((select text from sync_messages(pg_temp.c(), 0) where id = pg_temp.m(1)), null, 'the server keeps no text');
select throws_ok(format('select edit_message(%L, %L)', pg_temp.m(1), 'changed'), 'P0001', 'not_allowed', 'an encrypted message is not edited on the server');
select is((select type from send_encrypted(pg_temp.m(1), pg_temp.c(), 1, jsonb_build_array(pg_temp.env('a', 1)))), 'encrypted', 'a retry returns the first');
reset role;
select is((select count(*)::int from private.message_envelopes where message_id = pg_temp.m(1)), 2, 'two envelopes are kept');
select pg_temp.act_as('a');
select is((select body from e2e_envelopes(1, array[pg_temp.m(1)])), 'for-a1', 'phone 1 gets its own envelope');
select is((select sender_device from e2e_envelopes(2, array[pg_temp.m(1)])), 1, 'and knows which phone sent it');
select is((select body from e2e_envelopes(2, array[pg_temp.m(1)])), 'for-a2', 'phone 2 gets its own');
select lives_ok(format('select e2e_ack(1, %L)', array[pg_temp.m(1)]), 'phone 1 has it');
select is((select count(*)::int from e2e_envelopes(1, array[pg_temp.m(1)])), 0, 'its envelope is gone');
select is((select count(*)::int from e2e_envelopes(2, array[pg_temp.m(1)])), 1, 'the envelope of phone 2 is still there');
reset role;
select pg_temp.act_as('c');
select throws_ok(format('select * from e2e_envelopes(1, %L)', array[pg_temp.m(1)]), 'P0001', 'unknown_device', 'nobody else reads them');
reset role;

-- From phone 1 of a: to b, and to the other phone of a.
select pg_temp.act_as('a');
select throws_ok(format('select send_encrypted(%L, %L, 1, %L)', pg_temp.m(2), pg_temp.c(), jsonb_build_array(pg_temp.env('b', 1))),
  'P0001', 'devices_changed', 'my other phone must get it too');
select is((select type from send_encrypted(pg_temp.m(2), pg_temp.c(), 1, jsonb_build_array(pg_temp.env('a', 2), pg_temp.env('b', 1)))),
  'encrypted', 'to b and to my other phone');

-- Asking again -------------------------------------------------------------------------------------------
reset role;
select pg_temp.act_as('b');
select lives_ok(format('select e2e_ask_again(1, %L)', pg_temp.m(2)), 'the phone of b could not open it and asks again');
reset role;
select pg_temp.act_as('a');
select is((select count(*)::int from e2e_asked(1) where message_id = pg_temp.m(2)), 1, 'phone 1 of a sees the request');
select is((select count(*)::int from e2e_asked(2)), 0, 'not phone 2, which did not send it');
select throws_ok(format('select e2e_send_again(2, %L, %L, 1, 3::smallint, %L)', pg_temp.m(2), pg_temp.u('b'), 'again'),
  'P0001', 'not_allowed', 'only the sending phone answers');
select lives_ok(format('select e2e_send_again(1, %L, %L, 1, 3::smallint, %L)', pg_temp.m(2), pg_temp.u('b'), 'again'), 'it answers');
select is((select count(*)::int from e2e_asked(1)), 0, 'the request is done');
reset role;
select pg_temp.act_as('b');
select is((select body from e2e_envelopes(1, array[pg_temp.m(2)])), 'again', 'b gets the new envelope');
select throws_ok(format('select e2e_send_again(1, %L, %L, 1, 3::smallint, %L)', pg_temp.m(2), pg_temp.u('b'), 'x'),
  'P0001', 'not_allowed', 'b cannot write envelopes for a message of a');
reset role;

-- Unsending leaves nothing ------------------------------------------------------------------------------------------
select pg_temp.act_as('a');
select unsend_message(pg_temp.m(2));
reset role;
select is((select count(*)::int from private.message_envelopes where message_id = pg_temp.m(2)), 0, 'the envelopes of an unsent message go');

-- Without keys -------------------------------------------------------------------------------------------
select pg_temp.act_as('c');
insert into chat select open_direct_conversation(pg_temp.u('a'));
reset role;
select pg_temp.act_as('a');
select throws_ok(format('select send_encrypted(%L, %L, 1, %L)', pg_temp.m(3), (select open_direct_conversation(pg_temp.u('c'))),
  jsonb_build_array(pg_temp.env('a', 2))), 'P0001', 'no_keys', 'someone without keys cannot be written to encrypted');

-- Phones that go ------------------------------------------------------------------------------------------
select lives_ok($$ select e2e_forget(2) $$, 'a signs out on phone 2');
select is((select count(*)::int from e2e_devices_of(array[pg_temp.u('a')])), 1, 'its keys are gone');
select pg_temp.reg() from generate_series(1, 11);
select is((select count(*)::int from e2e_devices_of(array[pg_temp.u('a')])), 10, 'at most ten phones each');
reset role;
update private.e2e_devices set last_seen = now() - interval '40 days' where user_id = pg_temp.u('b');
select private.e2e_drop_stale();
select is((select count(*)::int from private.e2e_devices where user_id = pg_temp.u('b')), 0, 'a phone unused for a month is dropped');

-- Encrypted files -------------------------------------------------------------------------------------------
reset role;
create function pg_temp.f(n int, name text) returns text language sql stable as
  $$ select pg_temp.c() || '/' || pg_temp.u('b') || '/' || pg_temp.m(n) || '/' || name $$;
grant execute on function pg_temp.f(int, text) to public;
insert into private.uploads (path, user_id, size, mime, done) select f, pg_temp.u('b'), 1000, 'application/octet-stream', true
  from unnest(array[pg_temp.f(20, 'f1'), pg_temp.f(20, 'f2'), pg_temp.f(21, 'f1'), pg_temp.f(22, 'p')]) f;
select pg_temp.act_as('a');
select pg_temp.reg();
reset role;
select pg_temp.act_as('b');
select pg_temp.reg();
select is((select media ->> 'path' from send_encrypted(pg_temp.m(20), pg_temp.c(), (select max(device_id) from e2e_devices_of(array[pg_temp.u('b')])),
  (select jsonb_agg(pg_temp.env(case when d.user_id = pg_temp.u('a') then 'a' else 'b' end, d.device_id)) from e2e_devices_of(array[pg_temp.u('a'), pg_temp.u('b')]) d
    where not (d.user_id = pg_temp.u('b') and d.device_id = (select max(device_id) from e2e_devices_of(array[pg_temp.u('b')])))),
  null, false, jsonb_build_object('path', pg_temp.f(20, 'f1'), 'thumb_path', pg_temp.f(20, 'f2')))),
  pg_temp.f(20, 'f1'), 'an encrypted file is attached by where it is');
select is((select media ->> 'thumb_path' from sync_messages(pg_temp.c(), 0) where id = pg_temp.m(20)), pg_temp.f(20, 'f2'), 'and its thumbnail');
select is((select count(*)::int from jsonb_object_keys((select media from sync_messages(pg_temp.c(), 0) where id = pg_temp.m(20)))), 2,
  'the server knows nothing else about it');
reset role;
create function pg_temp.send(n int, files jsonb) returns text language plpgsql as $$
declare d int := (select max(device_id) from e2e_devices_of(array[pg_temp.u('b')]));
begin
  return (select type from send_encrypted(pg_temp.m(n), pg_temp.c(), d,
    (select jsonb_agg(pg_temp.env(case when x.user_id = pg_temp.u('a') then 'a' else 'b' end, x.device_id)) from e2e_devices_of(array[pg_temp.u('a'), pg_temp.u('b')]) x
      where not (x.user_id = pg_temp.u('b') and x.device_id = d)), null, false, files));
end $$;
grant execute on function pg_temp.send(int, jsonb) to public;
select pg_temp.act_as('b');
select throws_ok($$ select pg_temp.send(23, jsonb_build_object('path', pg_temp.f(23, 'f1'))) $$, 'P0001', 'invalid_media', 'a file that was never uploaded');
select throws_ok($$ select pg_temp.send(24, jsonb_build_object('path', pg_temp.f(20, 'f1'))) $$, 'P0001', 'invalid_media', 'or one of another message');
select is(pg_temp.send(21, jsonb_build_object('path', pg_temp.f(21, 'f1'), 'once', true)), 'encrypted', 'view once');
select is(pg_temp.send(22, jsonb_build_object('preview_path', pg_temp.f(22, 'p'))), 'encrypted', 'a link preview picture');
select is((select preview ->> 'image_path' from sync_messages(pg_temp.c(), 0) where id = pg_temp.m(22)), pg_temp.f(22, 'p'), 'kept as the preview picture');
reset role;
select pg_temp.act_as('a');
select is(private.can_read_media(pg_temp.f(20, 'f1')), true, 'the other person may fetch the file');
select is((select media ->> 'once' from open_once(pg_temp.m(21))), 'true', 'and open the view-once one, once');
select throws_ok(format('select open_once(%L)', pg_temp.m(21)), 'P0001', null, 'not twice');
reset role;
select is((select count(*)::int from private.file_deletions where path = pg_temp.f(21, 'f1')), 1, 'its file is then removed');

-- Edits, waiting envelopes and scheduling -------------------------------------------------------------------
reset role;
create function pg_temp.all_but(me text, dev int) returns jsonb language sql stable as $$
  select jsonb_agg(jsonb_build_object('user', d.user_id, 'device', d.device_id, 'kind', 2, 'body', 'v2'))
  from e2e_devices_of(array[pg_temp.u('a'), pg_temp.u('b')]) d where not (d.user_id = pg_temp.u(me) and d.device_id = dev) $$;
grant execute on function pg_temp.all_but(text, int) to public;
select pg_temp.act_as('b');
select is((select edited_at is not null from edit_encrypted(pg_temp.m(20), (select max(device_id) from e2e_devices_of(array[pg_temp.u('b')])),
  pg_temp.all_but('b', (select max(device_id) from e2e_devices_of(array[pg_temp.u('b')]))))), true, 'an encrypted message is edited');
reset role;
select pg_temp.act_as('a');
select ok(pg_temp.m(20) in (select e2e_pending((select max(device_id) from e2e_devices_of(array[pg_temp.u('a')])))), 'the edit waits for each phone');
select is((select body from e2e_envelopes((select max(device_id) from e2e_devices_of(array[pg_temp.u('a')])), array[pg_temp.m(20)])), 'v2', 'as a new envelope');
select throws_ok(format('select edit_encrypted(%L, %s, %L)', pg_temp.m(20), (select max(device_id) from e2e_devices_of(array[pg_temp.u('a')])),
  pg_temp.all_but('a', (select max(device_id) from e2e_devices_of(array[pg_temp.u('a')])))), 'P0001', 'not_allowed', 'only by its sender');
reset role;
update private.messages set sent_at = now() - interval '2 days' where id = pg_temp.m(22);
select pg_temp.act_as('b');
select throws_ok(format('select edit_encrypted(%L, %s, %L)', pg_temp.m(22), (select max(device_id) from e2e_devices_of(array[pg_temp.u('b')])),
  pg_temp.all_but('b', (select max(device_id) from e2e_devices_of(array[pg_temp.u('b')])))), 'P0001', 'not_allowed', 'and within a day');
select lives_ok(format('select schedule_encrypted(%L, %L, %s, %L, now() + interval ''1 hour'')', pg_temp.m(30), pg_temp.c(),
  (select max(device_id) from e2e_devices_of(array[pg_temp.u('b')])), pg_temp.all_but('b', (select max(device_id) from e2e_devices_of(array[pg_temp.u('b')])))),
  'an encrypted message is scheduled');
select is((select body from list_scheduled(pg_temp.c()) where id = pg_temp.m(30)), null, 'the server keeps no words for it');
reset role;
update private.scheduled_messages set send_at = now() - interval '1 second' where id = pg_temp.m(30);
select is(private.send_due() >= 1, true, 'it goes out on time');
select is((select type from private.messages where id = pg_temp.m(30)), 'encrypted', 'encrypted');
select is((select count(*)::int from private.message_envelopes where message_id = pg_temp.m(30)) > 0, true, 'with its envelopes');

set local role anon;
select throws_ok($$ select e2e_counts(1) $$, '42501', null, 'anon cannot');
reset role;

select * from finish();
rollback;
