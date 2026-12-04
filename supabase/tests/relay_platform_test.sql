begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;
-- Relay answers when a send is committed; here, straight away.
set constraints all immediate;

select no_plan();

insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-0000000006a1', 'pa@example.com', now()),  -- admin (owner)
  ('00000000-0000-0000-0000-0000000006a2', 'pb@example.com', now()),  -- asks for verification
  ('00000000-0000-0000-0000-0000000006a3', 'pc@example.com', now()),  -- another person
  ('00000000-0000-0000-0000-0000000006a4', 'pd@example.com', now());  -- a second admin later
update profiles set username = 'plat_' || right(id::text, 1), display_name = 'Platform ' || right(id::text, 1)
  where id::text like '00000000-0000-0000-0000-0000000006a_';

create function pg_temp.r() returns uuid language sql immutable as $$ select '7e1a7000-0000-4000-8000-000000000001'::uuid $$;
create function pg_temp.u(who text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-0000000006a' || who)::uuid $$;
create function pg_temp.act_as(who text) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object('sub', pg_temp.u(who), 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function pg_temp.chat(who text) returns uuid language sql stable security definer as $$
  select t.conversation_id from private.relay_threads t where t.user_id = pg_temp.u(who)
$$;
-- Relay's last message to someone: kind/stage/text.
create function pg_temp.last(who text) returns text language sql stable security definer as $$
  select (m.media ->> 'k') || '/' || coalesce(m.media ->> 'stage', '') || '/' || m.text from private.messages m
  where m.conversation_id = pg_temp.chat(who) and m.sender_id = pg_temp.r() order by m.seq desc limit 1
$$;
create function pg_temp.request(who text) returns uuid language sql stable security definer as $$
  select v.id from private.relay_verifications v where v.user_id = pg_temp.u(who) order by v.created_at desc limit 1
$$;
create function pg_temp.status(who text) returns text language sql stable security definer as $$
  select v.status from private.relay_verifications v where v.user_id = pg_temp.u(who) order by v.created_at desc limit 1
$$;
create function pg_temp.thread(who text) returns text language sql stable security definer as $$
  select t.mode || '/' || t.needs_admin || '/' || coalesce(t.awaiting, '') from private.relay_threads t where t.user_id = pg_temp.u(who)
$$;
-- An uploaded receipt, as Storage would record it.
create function pg_temp.receipt(who text, file text, tag text) returns text language sql security definer as $$
  insert into storage.objects (bucket_id, name, owner_id, metadata)
    values ('relay-receipts', pg_temp.u(who) || '/' || pg_temp.request(who) || '/' || file, pg_temp.u(who)::text,
      jsonb_build_object('size', 2048, 'mimetype', 'image/jpeg', 'eTag', tag))
    returning name
$$;
create function pg_temp.ann(t text) returns uuid language sql stable security definer as $$
  select a.id from private.relay_announcements a where a.title = t
$$;
grant execute on function pg_temp.ann(text), pg_temp.r(), pg_temp.u(text), pg_temp.act_as(text), pg_temp.chat(text), pg_temp.last(text),
  pg_temp.request(text), pg_temp.status(text), pg_temp.thread(text), pg_temp.receipt(text, text, text) to public;

insert into private.relay_admins (user_id, role) values (pg_temp.u('1'), 'owner');
-- Phones that take notifications.
insert into private.devices (fid, user_id) values ('fid-plat-2', pg_temp.u('2')), ('fid-plat-3', pg_temp.u('3'));

-- Admin functions are refused to everyone else ---------------------------------------------------
select pg_temp.act_as('2');
select throws_ok($$ select relay_admin_overview() $$, 'P0001', 'not_admin', 'not an admin: no overview');
select throws_ok($$ select relay_admin_save_settings('{"fee": 1}') $$, 'P0001', 'not_admin', 'no settings');
select throws_ok($$ select relay_admin_reply(pg_temp.u('3'), 'hi') $$, 'P0001', 'not_admin', 'no writing as Relay');
select throws_ok($$ select relay_admin_set_verified(pg_temp.u('2'), true) $$, 'P0001', 'not_admin', 'no badge for yourself');
select throws_ok($$ select relay_admin_thread(pg_temp.u('3')) $$, 'P0001', 'not_admin', 'no reading others'' Relay chats');
select is((relay_info() ->> 'admin')::boolean, false, 'the app is told: not an admin');

-- Verification is closed until an admin sets a fee and a QR -------------------------------------------
select send_message('00000000-0000-0000-0000-0000000061b1', pg_temp.chat('2'), 'I want to get verified');
select is(pg_temp.last('2'), 'auto//Verification isn''t open yet. We''ll announce it here when it is.', 'closed: Relay says so');
select is(pg_temp.request('2'), null, 'and no request is made');

select pg_temp.act_as('1');
select is((relay_info() ->> 'admin')::boolean, true, 'the owner is an admin');
select throws_ok($$ select relay_admin_save_settings('{"fee": -5}') $$, 'P0001', 'invalid_fee', 'fees are checked');
select throws_ok($$ select relay_admin_save_settings('{"password": "x"}') $$, 'P0001', 'invalid_settings', 'unknown settings refused');
select throws_ok($$ select relay_admin_save_settings('{"qr_path": "../../etc"}') $$, 'P0001', 'invalid_file', 'QR paths are checked');
select lives_ok($$ select relay_admin_save_settings('{"fee": 499, "qr_path": "settings/esewa.png", "requirements": ["A real profile photo"], "features": {"tickets": true}}') $$,
  'the owner opens verification');
select is((relay_admin_settings() -> 'features' ->> 'faq')::boolean, true, 'other switches stay as they were');

-- Asking ---------------------------------------------------------------------------------------------
select pg_temp.act_as('2');
select is((relay_info() ->> 'verificationOpen')::boolean, true, 'now open');
select send_message('00000000-0000-0000-0000-0000000061b2', pg_temp.chat('2'), 'how do i get verified?');
select ok(pg_temp.last('2') like 'verification/payment/Welcome to account verification!%Fee: NPR 499%', 'Relay explains, with the fee');
select is(pg_temp.status('2'), 'awaiting_payment', 'a request waits for payment');
reset role;
select is((select media ->> 'qr' from private.messages where conversation_id = pg_temp.chat('2') order by seq desc limit 1),
  'settings/esewa.png', 'the card carries the configured QR');
select is((select (media ->> 'fee')::numeric from private.messages where conversation_id = pg_temp.chat('2') order by seq desc limit 1),
  499::numeric, 'and the configured fee');
select pg_temp.act_as('2');
select relay_verify();
reset role;
select is((select count(*) from private.relay_verifications where user_id = pg_temp.u('2')), 1::bigint, 'asking again makes no second request');

-- Receipts -------------------------------------------------------------------------------------------
reset role;
select pg_temp.receipt('2', 'one.jpg', 'etag-one');
select pg_temp.receipt('3', 'stolen.jpg', 'etag-three');
select pg_temp.act_as('2');
select throws_ok(format($$ select relay_submit_receipt(%L, %L) $$, pg_temp.request('2'), pg_temp.u('3') || '/x/stolen.jpg'),
  'P0001', 'invalid_file', 'someone else''s file can''t be used');
select throws_ok(format($$ select relay_submit_receipt(%L, %L) $$, pg_temp.request('2'), pg_temp.u('2') || '/' || pg_temp.request('2') || '/missing.jpg'),
  'P0001', 'invalid_file', 'nor a file that isn''t there');
select lives_ok(format($$ select relay_submit_receipt(%L, %L, 'tx 123 abc', 499, 'paid by eSewa') $$, pg_temp.request('2'),
  pg_temp.u('2') || '/' || pg_temp.request('2') || '/one.jpg'), 'a receipt goes in');
select is(pg_temp.status('2'), 'pending', 'and the request waits for review');
select ok(pg_temp.last('2') like 'verification/received/Your verification request has been received successfully!%up to 1 hour%', 'Relay says it''s received');
select throws_ok(format($$ select relay_submit_receipt(%L, %L) $$, pg_temp.request('2'), pg_temp.u('2') || '/' || pg_temp.request('2') || '/one.jpg'),
  'P0001', 'not_open', 'no second receipt while one is being reviewed');
select throws_ok($$ select relay_admin_decide(pg_temp.request('2'), 'approve') $$, 'P0001', 'not_admin', 'nobody approves themselves');
select is((select verified_at from profiles where id = pg_temp.u('2')), null, 'not verified yet');

-- Waiting longer than promised
reset role;
update private.relay_verifications set submitted_at = now() - interval '2 hours' where id = pg_temp.request('2');
select is(private.relay_waiting_notices(), 1, 'a waiting message goes out');
select is(private.relay_waiting_notices(), 0, 'once per waiting period');
select ok(pg_temp.last('2') like 'verification/pending/Your verification request is still being reviewed%', 'saying it''s still being reviewed');

-- Review -----------------------------------------------------------------------------------------------
select pg_temp.act_as('1');
select is(jsonb_array_length(relay_admin_verifications('pending')), 1, 'the admin sees the pending request');
select is(relay_admin_verifications('pending') -> 0 -> 'receipts' -> 0 ->> 'transaction', 'TX123ABC', 'with its receipt');
select lives_ok($$ select relay_admin_note(pg_temp.request('2'), null, 'Amount matches') $$, 'notes can be added');
select throws_ok($$ select relay_admin_decide(pg_temp.request('2'), 'reject') $$, 'P0001', 'reason_needed', 'a rejection needs a reason');
select lives_ok($$ select relay_admin_decide(pg_temp.request('2'), 'approve') $$, 'approved');
select throws_ok($$ select relay_admin_decide(pg_temp.request('2'), 'approve') $$, 'P0001', 'already_decided', 'never twice');
select throws_ok($$ select relay_admin_decide(pg_temp.request('2'), 'reject', 'oops') $$, 'P0001', 'already_decided', 'and not undone by a reject');
reset role;
select isnt((select verified_at from profiles where id = pg_temp.u('2')), null, 'the badge is on');
select pg_temp.act_as('1');
select is((select verified from get_badges(array[pg_temp.u('2')])), true, 'and shows to others');
select ok(pg_temp.last('2') like 'verification/approved/Congratulations!%', 'Relay congratulates');
select ok((select count(*) from jsonb_array_elements(relay_admin_history(pg_temp.u('2')))) >= 4, 'the history has every step');
select ok(exists (select 1 from jsonb_array_elements(relay_admin_history(pg_temp.u('2'))) e where e ->> 'action' = 'note'), 'including the note');

-- The same receipt or payment can't be used again --------------------------------------------------------
select pg_temp.act_as('3');
select send_message('00000000-0000-0000-0000-0000000061c1', pg_temp.chat('3'), 'verify');
reset role;
select pg_temp.receipt('3', 'copy.jpg', 'etag-one');
select pg_temp.receipt('3', 'other.jpg', 'etag-other');
select pg_temp.act_as('3');
select throws_ok(format($$ select relay_submit_receipt(%L, %L) $$, pg_temp.request('3'), pg_temp.u('3') || '/' || pg_temp.request('3') || '/copy.jpg'),
  'P0001', 'duplicate_receipt', 'the same picture twice is refused');
select throws_ok(format($$ select relay_submit_receipt(%L, %L, 'TX123ABC') $$, pg_temp.request('3'), pg_temp.u('3') || '/' || pg_temp.request('3') || '/other.jpg'),
  'P0001', 'duplicate_transaction', 'so is the same transaction');
select lives_ok(format($$ select relay_submit_receipt(%L, %L, 'TX999') $$, pg_temp.request('3'), pg_temp.u('3') || '/' || pg_temp.request('3') || '/other.jpg'),
  'a new one goes in');
select pg_temp.act_as('1');
select lives_ok($$ select relay_admin_decide(pg_temp.request('3'), 'more', 'The amount is cut off') $$, 'the admin asks for more');
select ok(pg_temp.last('3') like 'verification/more/We need a little more%The amount is cut off%', 'Relay asks');
select lives_ok($$ select relay_admin_decide(pg_temp.request('3'), 'reject', 'Payment not found') $$, 'then rejects');
select ok(pg_temp.last('3') like 'verification/rejected/%Payment not found%apply again%', 'with the reason, and a way back');
select is((select verified_at from profiles where id = pg_temp.u('3')), null, 'no badge');

-- FAQ ------------------------------------------------------------------------------------------------
select lives_ok($$ select relay_admin_save_faq(null, null, 'How do I send photos?', 'Tap the + next to the message box, then Photos.',
  array['photo', 'picture', 'image']) $$, 'an FAQ is added');
select relay_admin_save_faq(null, null, 'How do I make video calls?', 'Open the chat and tap the camera button at the top.', array['video call']);
select pg_temp.act_as('3');
select send_message('00000000-0000-0000-0000-0000000061c2', pg_temp.chat('3'), 'how can i send a picture to my friend??');
select is(pg_temp.last('3'), 'auto//Tap the + next to the message box, then Photos.', 'a question in other words finds its answer');
select send_message('00000000-0000-0000-0000-0000000061c3', pg_temp.chat('3'), 'what is the meaning of life');
select ok(pg_temp.last('3') like 'auto//I don''t know the answer to that yet.%', 'an unknown one is passed on honestly');
select is(pg_temp.thread('3'), 'auto/true/', 'and waits for a person');
select send_message('00000000-0000-0000-0000-0000000061c4', pg_temp.chat('3'), 'help');
reset role;
select ok((select media -> 'chips' from private.messages where conversation_id = pg_temp.chat('3') order by seq desc limit 1) ? 'Get verified',
  'help shows the choices');
select is((select last_read_seq from private.conversation_members where conversation_id = pg_temp.chat('3') and user_id = pg_temp.r()),
  (select max(seq) from private.messages where conversation_id = pg_temp.chat('3') and sender_id = pg_temp.u('3')), 'Relay reads what it''s sent');

-- Tickets
select pg_temp.act_as('3');
select send_message('00000000-0000-0000-0000-0000000061c5', pg_temp.chat('3'), 'Report a problem');
select is(pg_temp.thread('3'), 'auto/true/report', 'Relay waits for the description');
select send_message('00000000-0000-0000-0000-0000000061c6', pg_temp.chat('3'), 'Someone keeps sending me spam');
select ok(pg_temp.last('3') like 'auto//Thanks. That''s ticket #%', 'a ticket number comes back');
select pg_temp.act_as('1');
select is(relay_admin_tickets('open') -> 0 ->> 'body', 'Someone keeps sending me spam', 'the admin sees the ticket');

-- Taking over ------------------------------------------------------------------------------------------
select is(jsonb_array_length(relay_admin_inbox('waiting')), 1, 'one person waits for an answer');
select ok((select count(*) from jsonb_array_elements(relay_admin_thread(pg_temp.u('3')))) >= 8, 'the admin reads that chat');
select lives_ok($$ select relay_admin_thread_state(pg_temp.u('3'), 'admin') $$, 'the admin takes over');
select pg_temp.act_as('3');
select send_message('00000000-0000-0000-0000-0000000061c7', pg_temp.chat('3'), 'how do i send photos');
select ok(pg_temp.last('3') not like 'auto//Tap the +%', 'no automatic answer while a person handles it');
select pg_temp.act_as('1');
select lives_ok($$ select relay_admin_reply(pg_temp.u('3'), 'Hi! I''m looking into it.') $$, 'the admin answers');
select is(pg_temp.last('3'), 'admin//Hi! I''m looking into it.', 'as the Relay team');
select is(pg_temp.thread('3'), 'admin/false/', 'answered');
select lives_ok($$ select relay_admin_thread_state(pg_temp.u('3'), 'auto', true) $$, 'handed back to automatic');
select is(jsonb_array_length(relay_admin_inbox('waiting')), 0, 'nobody waits');

-- Announcements ----------------------------------------------------------------------------------------
select lives_ok($$ select relay_admin_save_announcement(null, '{"title": "Maintenance", "body": "Back at 10pm", "category": "maintenance", "pinned": true}') $$,
  'an announcement is written');
reset role;
select is((select count(*) from private.relay_deliveries), 0::bigint, 'a draft goes nowhere');
select pg_temp.act_as('1');
select relay_admin_send_announcement(pg_temp.ann('Maintenance'));
reset role;
select is((select count(*) from private.relay_deliveries d join private.relay_announcements a on a.id = d.announcement_id where a.title = 'Maintenance'),
  (select count(*) from auth.users where id <> pg_temp.r() and email_confirmed_at is not null), 'sent to everyone once');
select is(private.relay_deliver_due(), 0, 'and never again');
select is(pg_temp.last('2'), 'announcement//Maintenance' || E'\n\n' || 'Back at 10pm', 'it lands in the Relay chat');
select pg_temp.act_as('2');
select isnt(relay_info() ->> 'pinned', null, 'pinned for everyone');
select pg_temp.act_as('1');
select relay_admin_save_announcement(pg_temp.ann('Maintenance'), '{"body": "Back at 11pm"}');
reset role;
select is(pg_temp.last('2'), 'announcement//Maintenance' || E'\n\n' || 'Back at 11pm', 'an edit changes it everywhere');
select pg_temp.act_as('1');
select relay_admin_remove_announcement(pg_temp.ann('Maintenance'), true);
reset role;
select is((select count(*) from private.messages m join private.relay_deliveries d on d.message_id = m.id where m.deleted_at is null), 0::bigint,
  'deleting takes it out of every chat');

-- Only the people asked for
select pg_temp.act_as('1');
select relay_admin_send_announcement(relay_admin_save_announcement(null, '{"body": "Thanks for being verified", "audience": {"kind": "verified"}}'));
reset role;
select is((select array_agg(d.user_id) from private.relay_deliveries d join private.relay_announcements a on a.id = d.announcement_id
  where a.body = 'Thanks for being verified'), array[pg_temp.u('2')], 'a verified-only one reaches only the verified');

-- Quiet announcements: no push, the message still arrives
select pg_temp.act_as('3');
select relay_set_prefs(announcements => false);
select pg_temp.act_as('1');
select relay_admin_send_announcement(relay_admin_save_announcement(null, '{"body": "Quiet one"}'));
reset role;
select is((select count(*) from private.push_outbox p join private.messages m on m.id = (p.payload ->> 'messageId')::uuid
  where m.text = 'Quiet one' and p.recipient_id = pg_temp.u('3')), 0::bigint, 'no push when switched off');
select is((select count(*) from private.push_outbox p join private.messages m on m.id = (p.payload ->> 'messageId')::uuid
  where m.text = 'Quiet one' and p.recipient_id = pg_temp.u('2')), 1::bigint, 'others still get one');

-- Scheduled
select pg_temp.act_as('1');
select relay_admin_send_announcement(relay_admin_save_announcement(null, '{"body": "Later"}'), now() + interval '1 hour');
reset role;
select is((select count(*) from private.relay_deliveries d join private.relay_announcements a on a.id = d.announcement_id where a.body = 'Later'),
  0::bigint, 'a scheduled one waits');
update private.relay_announcements set send_at = now() - interval '1 second' where body = 'Later';
select private.relay_tick();
select ok((select count(*) from private.relay_deliveries d join private.relay_announcements a on a.id = d.announcement_id where a.body = 'Later') > 0,
  'and goes when due');

-- GitHub releases
-- The real release check runs every 15 minutes, so a database may already remember one: start from none.
delete from private.relay_announcements where source = 'github';
delete from private.relay_releases;
select is(private.relay_release_announce('{"id": 1, "tag_name": "v1.0.0", "name": "Relay 1.0.0", "html_url": "https://github.com/x/y/releases/tag/v1.0.0", "body": "- old"}'),
  null, 'the first release seen is only remembered');
select isnt(private.relay_release_announce('{"id": 2, "tag_name": "v1.1.0", "name": "Relay 1.1.0", "html_url": "https://github.com/x/y/releases/tag/v1.1.0", "body": "- Faster chats\n\nInstall Relay-1.1.0-arm64.apk on most phones."}'),
  null, 'a newer one is announced');
select is(private.relay_release_announce('{"id": 2, "tag_name": "v1.1.0", "name": "Relay 1.1.0", "html_url": "https://github.com/x/y/releases/tag/v1.1.0"}'),
  null, 'once');
select is(private.relay_release_announce('{"id": 3, "tag_name": "v1.2.0-rc", "prerelease": true, "html_url": "https://github.com/x/y/releases/tag/v1.2.0-rc"}'),
  null, 'test builds aren''t announced');
select is((select body from private.relay_announcements where source = 'github'), E'A new version is now available.\n\nWhat''s new:\n- Faster chats',
  'with its notes, without the install line');
select is((select link from private.relay_announcements where source = 'github'), 'https://github.com/x/y/releases/tag/v1.1.0', 'and the release link');

-- Admins --------------------------------------------------------------------------------------------------
select pg_temp.act_as('1');
select lives_ok($$ select relay_admin_set_admin('plat_4', 'admin') $$, 'the owner adds an admin');
select pg_temp.act_as('4');
select throws_ok($$ select relay_admin_set_admin('plat_3', 'admin') $$, 'P0001', 'not_admin', 'admins don''t add admins');
select lives_ok($$ select relay_admin_overview() $$, 'but use the dashboard');
select pg_temp.act_as('1');
select throws_ok($$ select relay_admin_set_admin('plat_1', null) $$, 'P0001', 'last_owner', 'the last owner stays');
select ok((relay_admin_overview() ->> 'verified')::int >= 1, 'the overview counts the verified');

-- Relay's photo: in Relay's own avatar folder, put there by admins only.
select throws_ok($$ select relay_admin_profile(null, 'relay/photo.png') $$, 'P0001', 'invalid_file', 'Relay''s photo must be in its avatar folder');
select throws_ok($$ select relay_admin_profile(null, 'someone-else/photo.png') $$, 'P0001', 'invalid_file', 'not someone else''s');
select lives_ok($$ select relay_admin_profile('Updates and help', '7e1a7000-0000-4000-8000-000000000001/photo.png') $$, 'an admin sets it');
select lives_ok($$ insert into storage.objects (bucket_id, name, owner_id) values ('avatars', '7e1a7000-0000-4000-8000-000000000001/photo.png', auth.uid()::text) $$,
  'an admin uploads it');
select pg_temp.act_as('3');
select throws_ok($$ insert into storage.objects (bucket_id, name, owner_id) values ('avatars', '7e1a7000-0000-4000-8000-000000000001/fake.png', auth.uid()::text) $$,
  '42501', null, 'nobody else can put a photo there');
select ok(private.can_read_avatar('7e1a7000-0000-4000-8000-000000000001/photo.png'), 'everyone can see Relay''s photo');
select throws_ok($$ select relay_admin_profile(null, '7e1a7000-0000-4000-8000-000000000001/fake.png') $$, 'P0001', 'not_admin', 'or change it');

-- Only admins see Relay's old photos, and they can clear them away but never the one Relay is using.
reset role;
insert into storage.objects (bucket_id, name, owner_id) values ('avatars', '7e1a7000-0000-4000-8000-000000000001/old.webp', pg_temp.u('1')::text);
select pg_temp.act_as('3');
select is((select count(*)::int from storage.objects where bucket_id = 'avatars' and name like '7e1a7000-0000-4000-8000-000000000001/%'), 1,
  'people see only Relay''s current photo');
select pg_temp.act_as('1');
select is((select count(*)::int from storage.objects where bucket_id = 'avatars' and name like '7e1a7000-0000-4000-8000-000000000001/%'), 2,
  'admins see every photo in Relay''s folder');
-- As the Storage API does when it deletes.
select set_config('storage.allow_delete_query', 'true', true);
with d as (delete from storage.objects where bucket_id = 'avatars' and name like '7e1a7000-0000-4000-8000-000000000001/%' returning name)
select is((select array_agg(name) from d), array['7e1a7000-0000-4000-8000-000000000001/old.webp'], 'an admin removes the old photo, not the current one');
select pg_temp.act_as('3');
with d as (delete from storage.objects where bucket_id = 'avatars' and name like '7e1a7000-0000-4000-8000-000000000001/%' returning name)
select is((select count(*)::int from d), 0, 'nobody else removes Relay''s photo');
select set_config('storage.allow_delete_query', 'false', true);

-- Emptying one of Relay's texts brings back the built-in words.
select pg_temp.act_as('1');
select lives_ok($$ select relay_admin_save_settings('{"texts": {"menu": "Pick one"}}') $$, 'an admin rewords the menu');
reset role;
select is(private.relay_text('menu'), 'Pick one', 'Relay says the new words');
select pg_temp.act_as('1');
select lives_ok($$ select relay_admin_save_settings('{"texts": {"menu": null}}') $$, 'and empties it again');
reset role;
select is(private.relay_text('menu'), private.relay_default_text('menu'), 'Relay is back to the built-in words');
select ok(not ((select data -> 'texts' from private.relay_settings) ? 'menu'), 'nothing is kept for it');
select ok(private.relay_text('human') <> '', 'a text never saved still has words');
select pg_temp.act_as('1');
select throws_ok($$ select relay_admin_save_settings('{"texts": {"menu": ""}}') $$, 'P0001', 'invalid_settings', 'an empty text is sent as null, not ""');
select throws_ok($$ select relay_admin_save_settings('{"texts": {"menu": 5}}') $$, 'P0001', 'invalid_settings', 'texts are words');
reset role;

-- Requests through the API run with Supabase's safe-update guard, which refuses an UPDATE or DELETE without a WHERE.
-- Tests run as postgres and don't get the guard, so check the functions themselves.
select is(
  (select array_agg(distinct p.proname::text order by p.proname::text)
     from pg_proc p join pg_namespace n on n.oid = p.pronamespace, regexp_split_to_table(p.prosrc, ';') st
    where n.nspname in ('private', 'public') and p.proname like 'relay%'
      and st ~* '\m(update|delete\s+from)\s+(private|public|storage)\.\w+' and st !~* '\mwhere\M'),
  null, 'every Relay update and delete names its rows (the API refuses one without a WHERE)');

select * from finish();
rollback;
