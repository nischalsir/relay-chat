-- Relay platform: admins, settings, audit, verification, FAQ answers, tickets, admin inbox, announcements and
-- GitHub release announcements. Everything goes through security-definer functions; admin ones check the caller's
-- role on the server, whatever the app shows. See RELAY_PLATFORM.md.

create extension if not exists pg_trgm with schema extensions;

-- Admins -------------------------------------------------------------------------------------------
-- The first owner is added by hand on the live database, never here.
create table private.relay_admins (
  user_id uuid primary key references auth.users (id) on delete cascade,
  role text not null default 'admin' check (role in ('owner', 'admin')),
  added_by uuid references auth.users (id) on delete set null,
  added_at timestamptz not null default now()
);
alter table private.relay_admins enable row level security;

create function private.is_relay_admin(uid uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select uid is not null and exists (select 1 from private.relay_admins a where a.user_id = uid)
$$;

create function private.require_relay_admin(owner_only boolean default false) returns uuid
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if not exists (select 1 from private.relay_admins a where a.user_id = uid and (not owner_only or a.role = 'owner')) then
    raise exception 'not_admin';
  end if;
  return uid;
end $$;

-- Audit: every admin action and every verification change. Nothing updates or deletes it.
create table private.relay_audit (
  id bigint generated always as identity primary key,
  at timestamptz not null default clock_timestamp(),
  actor uuid references auth.users (id) on delete set null,
  action text not null,
  target_user uuid references auth.users (id) on delete set null,
  request_id uuid,
  details jsonb not null default '{}'
);
create index relay_audit_user on private.relay_audit (target_user, at desc);
create index relay_audit_request on private.relay_audit (request_id, at);
alter table private.relay_audit enable row level security;

create function private.relay_log(actor uuid, action text, target uuid, request uuid, details jsonb default '{}') returns void
language sql security definer set search_path = '' as $$
  insert into private.relay_audit (actor, action, target_user, request_id, details)
    values (actor, action, target, request, coalesce(details, '{}'))
$$;

-- Settings: one row, changed only by admins. Nothing about payment is assumed: verification stays closed until an
-- admin sets a fee and the eSewa QR.
create table private.relay_settings (
  id boolean primary key default true check (id),
  data jsonb not null,
  updated_at timestamptz not null default now(),
  updated_by uuid references auth.users (id) on delete set null
);
alter table private.relay_settings enable row level security;
insert into private.relay_settings (data) values (jsonb_build_object(
  'fee', null, 'currency', 'NPR', 'payment_method', 'eSewa', 'payment_note', '', 'qr_path', null,
  'requirements', '[]'::jsonb, 'wait_minutes', 60, 'allow_resubmit', true,
  'github_repo', 'nischalsir/relay-chat',
  'features', jsonb_build_object('auto_replies', true, 'faq', true, 'verification', true, 'tickets', true,
    'welcome', true, 'github', true),
  'texts', jsonb_build_object(
    'verify_intro', E'Welcome to account verification!\nI''ll guide you through the verification process.\nPlease review the verification requirements and payment instructions below.',
    'received', E'Your verification request has been received successfully!\nYour payment receipt is now awaiting review.\nVerification may take up to {wait}. We''ll send you another message as soon as your request has been reviewed.\nThank you for your patience!',
    'still_waiting', E'Your verification request is still being reviewed. It''s taking longer than usual, sorry about the wait. We''ll message you here as soon as it''s done.',
    'approved', E'Congratulations! \U0001F389\nYour account has been successfully verified!\nYour official verified badge is now active.\nThank you for being part of our community!',
    'rejected', E'Your verification request wasn''t approved.\nReason: {reason}',
    'more_info', E'We need a little more to check your payment: {reason}\nPlease send another receipt.',
    'not_open', 'Verification isn''t open yet. We''ll announce it here when it is.',
    'unknown', 'I don''t know the answer to that yet. I''ve passed your question to the Relay team, and someone will reply here.',
    'human', 'Okay. Someone from the Relay team will reply here. It can take a while.',
    'menu', 'Here''s what I can help with. Tap one, or just ask a question.')));

create function private.relay_setting(path text[]) returns jsonb
language sql stable security definer set search_path = '' as $$
  select s.data #> path from private.relay_settings s
$$;
create function private.relay_feature(name text) returns boolean
language sql stable security definer set search_path = '' as $$
  select coalesce((s.data -> 'features' ->> name)::boolean, false) from private.relay_settings s
$$;
create function private.relay_text(name text) returns text
language sql stable security definer set search_path = '' as $$
  select coalesce(s.data -> 'texts' ->> name, '') from private.relay_settings s
$$;
create function private.relay_wait_words() returns text
language sql stable security definer set search_path = '' as $$
  select case when m < 60 then m || ' minutes' when m = 60 then '1 hour'
    when m % 60 = 0 then (m / 60) || ' hours' else round(m / 60.0, 1) || ' hours' end
  from (select greatest(coalesce((s.data ->> 'wait_minutes')::int, 60), 1) m from private.relay_settings s) x
$$;
create function private.verification_open() returns boolean
language sql stable security definer set search_path = '' as $$
  select private.relay_feature('verification') and s.data ->> 'fee' is not null and s.data ->> 'qr_path' is not null
  from private.relay_settings s
$$;

-- Threads: waiting for a person's next message (a report, feedback) ---------------------------------------
alter table private.relay_threads add column awaiting text check (awaiting in ('report', 'bug', 'feedback'));

-- Verification ------------------------------------------------------------------------------------
create table private.relay_verifications (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users (id) on delete cascade,
  status text not null default 'awaiting_payment'
    check (status in ('awaiting_payment', 'pending', 'needs_more', 'approved', 'rejected', 'cancelled')),
  fee numeric, currency text,
  created_at timestamptz not null default now(),
  submitted_at timestamptz,
  decided_at timestamptz,
  decided_by uuid references auth.users (id) on delete set null,
  reason text check (char_length(reason) <= 500),
  waiting_notices int not null default 0,
  last_notice_at timestamptz
);
-- One open request per person.
create unique index relay_verifications_open on private.relay_verifications (user_id)
  where status in ('awaiting_payment', 'pending', 'needs_more');
create index relay_verifications_status on private.relay_verifications (status, submitted_at);
alter table private.relay_verifications enable row level security;

create table private.relay_receipts (
  id uuid primary key default gen_random_uuid(),
  request_id uuid not null references private.relay_verifications (id) on delete cascade,
  user_id uuid not null references auth.users (id) on delete cascade,
  path text not null unique,
  file_hash text,
  transaction_id text check (char_length(transaction_id) between 4 and 64),
  amount numeric check (amount > 0 and amount < 1000000),
  note text check (char_length(note) <= 500),
  created_at timestamptz not null default now()
);
-- The same receipt, or the same payment, can't be used twice.
create unique index relay_receipts_hash on private.relay_receipts (file_hash) where file_hash is not null;
create unique index relay_receipts_transaction on private.relay_receipts (upper(transaction_id)) where transaction_id is not null;
create index relay_receipts_request on private.relay_receipts (request_id);
alter table private.relay_receipts enable row level security;

-- Storage: receipts are private (the owner uploads into their own open request, admins read; nobody changes or
-- deletes them). Relay's own files (eSewa QR, announcement pictures) are readable by signed-in people, written by admins.
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types) values
  ('relay-receipts', 'relay-receipts', false, 5242880, array['image/jpeg', 'image/png', 'image/webp', 'application/pdf']),
  ('relay-files', 'relay-files', false, 52428800, array['image/jpeg', 'image/png', 'image/webp', 'image/gif', 'video/mp4'])
  on conflict (id) do nothing;

create function private.may_upload_receipt(folder text, request text) returns boolean
language sql stable security definer set search_path = '' as $$
  select folder = (select auth.uid())::text and exists (
    select 1 from private.relay_verifications v
    where v.id::text = request and v.user_id = (select auth.uid()) and v.status in ('awaiting_payment', 'needs_more'))
$$;
create function private.is_relay_admin_now() returns boolean
language sql stable security definer set search_path = '' as $$ select private.is_relay_admin((select auth.uid())) $$;

create policy "upload own receipt" on storage.objects for insert to authenticated
  with check (bucket_id = 'relay-receipts'
    and private.may_upload_receipt((storage.foldername(name))[1], (storage.foldername(name))[2]));
create policy "read own receipts, admins all" on storage.objects for select to authenticated
  using (bucket_id = 'relay-receipts'
    and ((storage.foldername(name))[1] = (select auth.uid())::text or private.is_relay_admin_now()));
create policy "read relay files" on storage.objects for select to authenticated using (bucket_id = 'relay-files');
create policy "admins add relay files" on storage.objects for insert to authenticated
  with check (bucket_id = 'relay-files' and private.is_relay_admin_now());
create policy "admins change relay files" on storage.objects for update to authenticated
  using (bucket_id = 'relay-files' and private.is_relay_admin_now());
create policy "admins remove relay files" on storage.objects for delete to authenticated
  using (bucket_id = 'relay-files' and private.is_relay_admin_now());
-- Relay's photo sits with everyone's photos (readable once it's Relay's), put there by admins.
create policy "admins add relay photo" on storage.objects for insert to authenticated
  with check (bucket_id = 'avatars' and (storage.foldername(name))[1] = '7e1a7000-0000-4000-8000-000000000001'
    and private.is_relay_admin_now());

-- What the verification card shows.
create function private.relay_payment_card(request uuid, stage text) returns jsonb
language sql stable security definer set search_path = '' as $$
  select jsonb_build_object('k', 'verification', 'stage', stage, 'request', request,
    'fee', s.data -> 'fee', 'currency', s.data ->> 'currency', 'method', s.data ->> 'payment_method',
    'note', s.data ->> 'payment_note', 'qr', s.data ->> 'qr_path', 'requirements', coalesce(s.data -> 'requirements', '[]'))
  from private.relay_settings s
$$;

create function private.relay_fee_words() returns text
language sql stable security definer set search_path = '' as $$
  select 'Fee: ' || coalesce(s.data ->> 'currency', '') || ' ' || (s.data ->> 'fee') || ', paid with ' ||
    coalesce(s.data ->> 'payment_method', 'eSewa') || '. Update Relay to see the QR code and send your receipt.'
  from private.relay_settings s
$$;

create function private.relay_start_verification(uid uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  open_one private.relay_verifications;
  request uuid;
begin
  if exists (select 1 from public.profiles p where p.id = uid and p.verified_at is not null) then
    perform private.relay_say(uid, E'Your account is already verified ✅', jsonb_build_object('k', 'auto'));
    return;
  end if;
  select v.* into open_one from private.relay_verifications v
    where v.user_id = uid and v.status in ('awaiting_payment', 'pending', 'needs_more');
  if open_one.id is not null and open_one.status = 'pending' then
    perform private.relay_say(uid, 'Your receipt is with the Relay team for review. We''ll message you here as soon as it''s checked.',
      jsonb_build_object('k', 'verification', 'stage', 'pending', 'request', open_one.id));
    return;
  end if;
  if not private.verification_open() then
    perform private.relay_say(uid, private.relay_text('not_open'), jsonb_build_object('k', 'auto'));
    return;
  end if;
  request := open_one.id;
  if request is null then
    insert into private.relay_verifications (user_id, fee, currency)
      select uid, (s.data ->> 'fee')::numeric, s.data ->> 'currency' from private.relay_settings s
      returning id into request;
    perform private.relay_log(null, 'verification_started', uid, request);
  end if;
  perform private.relay_say(uid, private.relay_text('verify_intro') || E'\n\n' || private.relay_fee_words(),
    private.relay_payment_card(request, case when open_one.status = 'needs_more' then 'more' else 'payment' end));
end $$;

create function private.relay_status(uid uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  v private.relay_verifications;
begin
  select x.* into v from private.relay_verifications x where x.user_id = uid order by x.created_at desc limit 1;
  if exists (select 1 from public.profiles p where p.id = uid and p.verified_at is not null) then
    perform private.relay_say(uid, E'Your account is verified ✅', jsonb_build_object('k', 'auto'));
  elsif v.id is null or v.status = 'cancelled' then
    perform private.relay_say(uid, 'You haven''t asked for verification. Type "verify" to start.',
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Get verified')));
  else
    perform private.relay_say(uid, case v.status
        when 'awaiting_payment' then 'We''re waiting for your payment receipt.'
        when 'needs_more' then 'We need another receipt from you: ' || coalesce(v.reason, '')
        when 'pending' then 'Your receipt is with the Relay team for review.'
        when 'approved' then 'Your request was approved.'
        else 'Your last request wasn''t approved. Reason: ' || coalesce(v.reason, '') end,
      jsonb_build_object('k', 'verification', 'stage', case v.status when 'awaiting_payment' then 'payment'
        when 'needs_more' then 'more' when 'rejected' then 'rejected' when 'approved' then 'approved' else 'pending' end,
        'request', v.id, 'reason', v.reason));
  end if;
end $$;

-- From the app's verification card.
create function private.relay_verify() returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  perform private.check_rate(uid, 'relay_verify', 10, interval '1 hour');
  perform private.relay_start_verification(uid);
end $$;

create function private.relay_submit_receipt(request uuid, file_path text, transaction text, paid numeric, words text)
returns void language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  v private.relay_verifications;
  obj storage.objects;
  hash text;
  clean_tx text := nullif(upper(regexp_replace(coalesce(transaction, ''), '\s', '', 'g')), '');
begin
  perform private.check_rate(uid, 'relay_receipt', 6, interval '1 hour');
  select x.* into v from private.relay_verifications x where x.id = request and x.user_id = uid for update;
  if v.id is null then raise exception 'not_found'; end if;
  if v.status not in ('awaiting_payment', 'needs_more') then raise exception 'not_open'; end if;
  if file_path is null or file_path not like uid::text || '/' || request::text || '/%' then raise exception 'invalid_file'; end if;
  select o.* into obj from storage.objects o where o.bucket_id = 'relay-receipts' and o.name = file_path;
  if obj.id is null or obj.owner_id is distinct from uid::text then raise exception 'invalid_file'; end if;
  if coalesce((obj.metadata ->> 'size')::bigint, 0) not between 1 and 5242880
      or coalesce(obj.metadata ->> 'mimetype', '') not in ('image/jpeg', 'image/png', 'image/webp', 'application/pdf') then
    raise exception 'invalid_file';
  end if;
  if clean_tx is not null and clean_tx !~ '^[A-Z0-9-]{4,64}$' then raise exception 'invalid_transaction'; end if;
  if paid is not null and (paid <= 0 or paid >= 1000000) then raise exception 'invalid_amount'; end if;
  if char_length(words) > 500 then raise exception 'invalid_text'; end if;
  hash := nullif(obj.metadata ->> 'eTag', '');
  if hash is not null and exists (select 1 from private.relay_receipts r where r.file_hash = hash) then
    raise exception 'duplicate_receipt';
  end if;
  if clean_tx is not null and exists (select 1 from private.relay_receipts r where upper(r.transaction_id) = clean_tx) then
    raise exception 'duplicate_transaction';
  end if;
  insert into private.relay_receipts (request_id, user_id, path, file_hash, transaction_id, amount, note)
    values (request, uid, file_path, hash, clean_tx, paid, nullif(btrim(coalesce(words, '')), ''));
  update private.relay_verifications x set status = 'pending', submitted_at = now(), reason = null,
      waiting_notices = 0, last_notice_at = null
    where x.id = request;
  perform private.relay_log(uid, 'receipt_submitted', uid, request,
    jsonb_build_object('path', file_path, 'transaction', clean_tx, 'amount', paid));
  perform private.relay_say(uid, replace(private.relay_text('received'), '{wait}', private.relay_wait_words()),
    jsonb_build_object('k', 'verification', 'stage', 'received', 'request', request, 'receipt', file_path));
exception when unique_violation then
  raise exception 'duplicate_receipt';
end $$;

create function private.relay_cancel_verification(request uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  update private.relay_verifications v set status = 'cancelled', decided_at = now()
    where v.id = request and v.user_id = uid and v.status in ('awaiting_payment', 'needs_more');
  if not found then raise exception 'not_open'; end if;
  perform private.relay_log(uid, 'verification_cancelled', uid, request);
  perform private.relay_say(uid, 'Okay, your verification request is cancelled. Type "verify" any time to start again.',
    jsonb_build_object('k', 'verification', 'stage', 'cancelled', 'request', request));
end $$;

-- Badge changes go through here only.
create function private.relay_set_badge(uid uuid, verified boolean) returns void
language plpgsql security definer set search_path = '' as $$
begin
  perform set_config('relay.badge', 'on', true);
  update public.profiles p set verified_at = case when verified then coalesce(p.verified_at, now()) end where p.id = uid;
  perform set_config('relay.badge', 'off', true);
end $$;

create function private.relay_admin_decide(request uuid, decision text, why text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
  v private.relay_verifications;
  said text := nullif(btrim(coalesce(why, '')), '');
begin
  if decision not in ('approve', 'reject', 'more') then raise exception 'invalid_decision'; end if;
  if decision <> 'approve' and said is null then raise exception 'reason_needed'; end if;
  if char_length(said) > 500 then raise exception 'invalid_text'; end if;
  select x.* into v from private.relay_verifications x where x.id = request for update;
  if v.id is null then raise exception 'not_found'; end if;
  -- Decided once: a second tap, or a second admin, changes nothing.
  if v.status not in ('pending', 'needs_more', 'awaiting_payment') then raise exception 'already_decided'; end if;
  if decision = 'approve' and not exists (select 1 from private.relay_receipts r where r.request_id = request) then
    raise exception 'no_receipt';
  end if;
  update private.relay_verifications x set
      status = case decision when 'approve' then 'approved' when 'reject' then 'rejected' else 'needs_more' end,
      decided_at = case when decision = 'more' then null else now() end, decided_by = admin, reason = said
    where x.id = request;
  perform private.relay_log(admin, 'verification_' || decision, v.user_id, request, jsonb_build_object('reason', said));
  if decision = 'approve' then
    perform private.relay_set_badge(v.user_id, true);
    perform private.relay_say(v.user_id, private.relay_text('approved'),
      jsonb_build_object('k', 'verification', 'stage', 'approved', 'request', request));
  elsif decision = 'reject' then
    perform private.relay_say(v.user_id, replace(private.relay_text('rejected'), '{reason}', said) ||
        case when coalesce((private.relay_setting('{allow_resubmit}'))::boolean, true)
          then E'\nYou can apply again: type "verify".' else '' end,
      jsonb_build_object('k', 'verification', 'stage', 'rejected', 'request', request, 'reason', said));
  else
    perform private.relay_say(v.user_id, replace(private.relay_text('more_info'), '{reason}', said),
      private.relay_payment_card(request, 'more') || jsonb_build_object('reason', said));
  end if;
end $$;

create function private.relay_admin_set_verified(target uuid, verified boolean, why text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  if target is null or target = private.relay_id() then raise exception 'invalid_user'; end if;
  if not verified and nullif(btrim(coalesce(why, '')), '') is null then raise exception 'reason_needed'; end if;
  perform private.relay_set_badge(target, verified);
  perform private.relay_log(admin, case when verified then 'badge_given' else 'badge_removed' end, target, null,
    jsonb_build_object('reason', why));
  if not verified then
    perform private.relay_say(target, 'Your verified badge was removed. Reason: ' || btrim(why),
      jsonb_build_object('k', 'verification', 'stage', 'removed', 'reason', btrim(why)));
  end if;
end $$;

create function private.relay_admin_note(request uuid, target uuid, words text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  if nullif(btrim(coalesce(words, '')), '') is null or char_length(words) > 1000 then raise exception 'invalid_text'; end if;
  perform private.relay_log(admin, 'note', coalesce(target, (select v.user_id from private.relay_verifications v where v.id = request)),
    request, jsonb_build_object('note', btrim(words)));
end $$;

-- Requests by status, with each person's receipts.
create function private.relay_admin_verifications(wanted text) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  return coalesce((select jsonb_agg(y.card order by y.sort desc) from (
    select jsonb_build_object('id', v.id, 'user', v.user_id, 'username', p.username, 'name', p.display_name,
        'avatar', p.avatar_path, 'verified', p.verified_at is not null, 'joined', u.created_at, 'status', v.status,
        'fee', v.fee, 'currency', v.currency, 'created', v.created_at, 'submitted', v.submitted_at,
        'decided', v.decided_at, 'reason', v.reason,
        'receipts', coalesce((select jsonb_agg(jsonb_build_object('path', r.path, 'transaction', r.transaction_id,
            'amount', r.amount, 'note', r.note, 'at', r.created_at) order by r.created_at)
          from private.relay_receipts r where r.request_id = v.id), '[]')) as card,
      coalesce(v.submitted_at, v.created_at) as sort
    from private.relay_verifications v
    join public.profiles p on p.id = v.user_id
    join auth.users u on u.id = v.user_id
    where wanted is null or v.status = wanted
    order by coalesce(v.submitted_at, v.created_at) desc limit 200) y), '[]');
end $$;

-- A person's verification history: requests, decisions and notes.
create function private.relay_admin_history(target uuid) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  return coalesce((select jsonb_agg(jsonb_build_object('at', a.at, 'action', a.action, 'request', a.request_id,
      'by', coalesce(p.display_name, p.username), 'details', a.details) order by a.at desc)
    from private.relay_audit a left join public.profiles p on p.id = a.actor
    where a.target_user = target), '[]');
end $$;

-- Waiting longer than promised: say so, once per waiting period, three times at most.
create function private.relay_waiting_notices() returns int
language plpgsql security definer set search_path = '' as $$
declare
  v private.relay_verifications;
  wait interval := make_interval(mins => greatest(coalesce((private.relay_setting('{wait_minutes}'))::int, 60), 1));
  n int := 0;
begin
  for v in select x.* from private.relay_verifications x
      where x.status = 'pending' and x.waiting_notices < 3
        and coalesce(x.last_notice_at, x.submitted_at) + wait < now()
      for update skip locked loop
    perform private.relay_say(v.user_id, private.relay_text('still_waiting'),
      jsonb_build_object('k', 'verification', 'stage', 'pending', 'request', v.id));
    update private.relay_verifications x set waiting_notices = x.waiting_notices + 1, last_notice_at = now() where x.id = v.id;
    n := n + 1;
  end loop;
  return n;
end $$;

-- FAQ ----------------------------------------------------------------------------------------------
create table private.relay_faq_categories (
  id uuid primary key default gen_random_uuid(),
  name text not null unique check (char_length(name) between 1 and 60),
  position int not null default 0
);
create table private.relay_faq (
  id uuid primary key default gen_random_uuid(),
  category_id uuid references private.relay_faq_categories (id) on delete set null,
  question text not null check (char_length(question) between 3 and 200),
  answer text not null check (char_length(answer) between 1 and 3000),
  keywords text[] not null default '{}',
  published boolean not null default true,
  position int not null default 0,
  hits int not null default 0,
  updated_at timestamptz not null default now(),
  updated_by uuid references auth.users (id) on delete set null
);
create index relay_faq_question on private.relay_faq using gin (lower(question) extensions.gin_trgm_ops);
alter table private.relay_faq_categories enable row level security;
alter table private.relay_faq enable row level security;

-- Words only: lower case, no punctuation, one space.
create function private.relay_words(t text) returns text
language sql immutable set search_path = '' as $$
  select btrim(regexp_replace(regexp_replace(lower(coalesce(t, '')), '[^[:alnum:]\s]', ' ', 'g'), '\s+', ' ', 'g'))
$$;

-- The best published answers for a question: closeness of the wording, plus keywords that appear.
create function private.relay_faq_search(q text, max_rows int default 3)
returns table (id uuid, question text, answer text, score real)
language sql stable security definer set search_path = '' as $$
  with w as (select private.relay_words(q) as q)
  select f.id, f.question, f.answer,
    (greatest(extensions.similarity(private.relay_words(f.question), w.q),
              extensions.word_similarity(w.q, private.relay_words(f.question)),
              extensions.word_similarity(private.relay_words(f.question), w.q))
     + least(0.45, 0.15 * (select count(*) from unnest(f.keywords) k
                           where k <> '' and (' ' || w.q || ' ') like ('% ' || private.relay_words(k) || ' %'))))::real
  from private.relay_faq f, w
  where f.published and w.q <> ''
  order by 4 desc, f.position
  limit max_rows
$$;

-- Tickets ------------------------------------------------------------------------------------------
create table private.relay_tickets (
  id uuid primary key default gen_random_uuid(),
  number bigint generated always as identity unique,
  user_id uuid not null references auth.users (id) on delete cascade,
  kind text not null check (kind in ('help', 'report', 'bug', 'feedback')),
  body text not null check (char_length(body) between 1 and 4000),
  status text not null default 'open' check (status in ('open', 'answered', 'closed')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  closed_at timestamptz
);
create index relay_tickets_status on private.relay_tickets (status, created_at desc);
create index relay_tickets_user on private.relay_tickets (user_id, created_at desc);
alter table private.relay_tickets enable row level security;

create function private.relay_open_ticket(uid uuid, what text, words text) returns bigint
language plpgsql security definer set search_path = '' as $$
declare
  n bigint;
begin
  perform private.check_rate(uid, 'relay_ticket', 10, interval '1 day');
  insert into private.relay_tickets (user_id, kind, body) values (uid, what, left(btrim(words), 4000)) returning number into n;
  update private.relay_threads t set needs_admin = (what <> 'feedback') or t.needs_admin, resolved_at = null,
      awaiting = null
    where t.user_id = uid;
  perform private.relay_say(uid, case what
      when 'feedback' then 'Thank you! Your feedback is saved as ticket #' || n || '. The Relay team reads every one.'
      else 'Thanks. That''s ticket #' || n || '. The Relay team will reply here.' end,
    jsonb_build_object('k', 'auto', 'ticket', n));
  return n;
end $$;

-- Automatic replies --------------------------------------------------------------------------------
create function private.relay_menu(uid uuid) returns void
language sql security definer set search_path = '' as $$
  select private.relay_say(uid, private.relay_text('menu'), jsonb_build_object('k', 'auto', 'chips',
    jsonb_build_array('Get verified', 'Verification status', 'Report a problem', 'Send feedback', 'Talk to a person')))
$$;

create function private.relay_answer(uid uuid, words text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  q text := private.relay_words(words);
  thread private.relay_threads;
  best_id uuid;
  best_question text;
  best_answer text;
  best_score real;
  others jsonb;
begin
  select t.* into thread from private.relay_threads t where t.user_id = uid for update;
  -- Someone sending a lot gets no more automatic replies for a while.
  if (select count(*) from private.messages m where m.conversation_id = thread.conversation_id and m.sender_id = uid
      and m.sent_at > clock_timestamp() - interval '1 minute') > 12 then
    return;
  end if;

  if thread.awaiting is not null then
    if q in ('cancel', 'stop', 'never mind', 'nevermind') then
      update private.relay_threads t set awaiting = null where t.user_id = uid;
      perform private.relay_say(uid, 'Okay, cancelled.', jsonb_build_object('k', 'auto'));
    else
      perform private.relay_open_ticket(uid, thread.awaiting, words);
    end if;
    return;
  end if;

  if q in ('help', 'menu', 'hi', 'hello', 'hey', 'start', 'namaste', 'options') then
    perform private.relay_menu(uid);
  elsif q in ('get verified', 'verify', 'verification', 'verify me', 'get verification')
      or (q ~ '\m(verify|verified|verification|tick|badge)\M'
          and q ~ '\m(get|want|apply|request|start|need|become|pay|buy|how do i|how can i)\M'
          and q !~ '\m(mean|means|meaning|what is|whats|why)\M') then
    if private.relay_feature('verification') then perform private.relay_start_verification(uid);
    else perform private.relay_say(uid, private.relay_text('not_open'), jsonb_build_object('k', 'auto')); end if;
  elsif q in ('verification status', 'status', 'my status') then
    perform private.relay_status(uid);
  elsif q in ('talk to a person', 'human', 'agent', 'admin', 'person', 'talk to someone', 'support') then
    update private.relay_threads t set needs_admin = true, resolved_at = null where t.user_id = uid;
    perform private.relay_say(uid, private.relay_text('human'), jsonb_build_object('k', 'auto'));
  elsif private.relay_feature('tickets') and q in ('report a problem', 'report', 'report a bug', 'bug', 'send feedback', 'feedback') then
    update private.relay_threads t set awaiting = case when q like '%feedback%' then 'feedback'
        when q like '%bug%' then 'bug' else 'report' end
      where t.user_id = uid;
    perform private.relay_say(uid, case when q like '%feedback%'
        then 'What would you like to tell us? Send it in one message (or "cancel").'
        else 'Tell us what happened in one message: who or what, and when. (Or "cancel".)' end,
      jsonb_build_object('k', 'auto'));
  else
    if private.relay_feature('faq') then
      select s.id, s.question, s.answer, s.score into best_id, best_question, best_answer, best_score
        from private.relay_faq_search(words, 1) s;
    end if;
    if best_id is not null and best_score >= 0.45 then
      update private.relay_faq f set hits = f.hits + 1 where f.id = best_id;
      select jsonb_agg(s.question) into others from private.relay_faq_search(words, 3) s where s.id <> best_id and s.score >= 0.25;
      perform private.relay_say(uid, best_answer, jsonb_build_object('k', 'auto', 'title', best_question, 'faq', best_id,
        'chips', coalesce(others, '[]'::jsonb) || jsonb_build_array('Talk to a person')));
    else
      if private.relay_feature('faq') then
        select jsonb_agg(s.question) into others from private.relay_faq_search(words, 3) s where s.score >= 0.25;
      end if;
      update private.relay_threads t set needs_admin = true, resolved_at = null where t.user_id = uid;
      perform private.relay_say(uid, private.relay_text('unknown') ||
          case when others is not null then E'\nThese might help meanwhile:' else '' end,
        jsonb_build_object('k', 'auto', 'chips', coalesce(others, '[]'::jsonb)));
    end if;
  end if;
end $$;

-- After a person's message to Relay is saved (at the end of the send, so it comes first).
create function private.relay_on_message() returns trigger
language plpgsql security definer set search_path = '' as $$
declare
  thread private.relay_threads;
begin
  if new.sender_id = private.relay_id() or new.type <> 'text' or new.deleted_at is not null then return null; end if;
  select t.* into thread from private.relay_threads t where t.conversation_id = new.conversation_id;
  if thread.user_id is null or thread.user_id <> new.sender_id then return null; end if;
  update private.relay_threads t set last_user_message_at = new.sent_at, resolved_at = null where t.user_id = thread.user_id;
  -- Relay has read it.
  update private.conversation_members m set last_delivered_seq = greatest(m.last_delivered_seq, new.seq),
      last_read_seq = greatest(m.last_read_seq, new.seq), shared_read_seq = greatest(m.shared_read_seq, new.seq)
    where m.conversation_id = new.conversation_id and m.user_id = private.relay_id();
  perform private.hint(new.conversation_id, 'receipt', 0);
  if thread.mode = 'admin' or not private.relay_feature('auto_replies') then
    update private.relay_threads t set needs_admin = true where t.user_id = thread.user_id;
    return null;
  end if;
  perform private.relay_answer(thread.user_id, new.text);
  return null;
end $$;
create constraint trigger relay_on_message after insert on private.messages
  deferrable initially deferred for each row execute function private.relay_on_message();

-- Admin inbox --------------------------------------------------------------------------------------
create function private.relay_admin_inbox(wanted text) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  return coalesce((select jsonb_agg(x.card order by x.at desc nulls last) from (
    select jsonb_build_object('user', t.user_id, 'username', p.username, 'name', p.display_name, 'avatar', p.avatar_path,
        'verified', p.verified_at is not null, 'mode', t.mode, 'needsAdmin', t.needs_admin, 'assignedTo', t.assigned_to,
        'resolved', t.resolved_at, 'at', t.last_user_message_at,
        'last', (select left(m.text, 200) from private.messages m where m.conversation_id = t.conversation_id
                   and m.sender_id = t.user_id and m.deleted_at is null order by m.seq desc limit 1),
        'openTickets', (select count(*) from private.relay_tickets k where k.user_id = t.user_id and k.status <> 'closed')) card,
      t.last_user_message_at at
    from private.relay_threads t join public.profiles p on p.id = t.user_id
    where t.last_user_message_at is not null
      and (wanted = 'all' or (wanted = 'waiting' and t.needs_admin) or (wanted = 'mine' and t.assigned_to = admin)
           or (wanted = 'manual' and t.mode = 'admin'))
    order by t.last_user_message_at desc limit 300) x), '[]');
end $$;

-- One person's Relay chat, newest last, for the admin to read and answer.
create function private.relay_admin_thread(target uuid, before_seq bigint, max_rows int) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
  chat uuid := (select t.conversation_id from private.relay_threads t where t.user_id = target);
begin
  if chat is null then raise exception 'not_found'; end if;
  return coalesce((select jsonb_agg(x.card order by x.seq) from (
    select jsonb_build_object('id', m.id, 'seq', m.seq, 'fromRelay', m.sender_id = private.relay_id(), 'type', m.type,
        'text', m.text, 'payload', m.media, 'at', m.sent_at, 'deleted', m.deleted_at is not null) card, m.seq
    from private.messages m where m.conversation_id = chat and (before_seq is null or m.seq < before_seq)
    order by m.seq desc limit least(greatest(coalesce(max_rows, 50), 1), 200)) x), '[]');
end $$;

create function private.relay_admin_reply(target uuid, words text) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
  msg uuid;
begin
  if nullif(btrim(coalesce(words, '')), '') is null or char_length(words) > 4000 then raise exception 'invalid_text'; end if;
  if not exists (select 1 from private.relay_threads t where t.user_id = target) then raise exception 'not_found'; end if;
  msg := private.relay_say(target, btrim(words), jsonb_build_object('k', 'admin'));
  update private.relay_threads t set needs_admin = false, assigned_to = coalesce(t.assigned_to, admin) where t.user_id = target;
  update private.relay_tickets k set status = 'answered', updated_at = now() where k.user_id = target and k.status = 'open';
  perform private.relay_log(admin, 'reply', target, null, jsonb_build_object('message', msg));
  return msg;
end $$;

create function private.relay_admin_thread_state(target uuid, new_mode text, resolve boolean, assign uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  if new_mode is not null and new_mode not in ('auto', 'admin') then raise exception 'invalid_mode'; end if;
  if assign is not null and not private.is_relay_admin(assign) then raise exception 'not_admin'; end if;
  update private.relay_threads t set
      mode = coalesce(new_mode, t.mode),
      needs_admin = case when resolve then false else t.needs_admin end,
      resolved_at = case when resolve then now() else t.resolved_at end,
      assigned_to = coalesce(assign, t.assigned_to)
    where t.user_id = target;
  if not found then raise exception 'not_found'; end if;
  perform private.relay_log(admin, 'thread', target, null,
    jsonb_build_object('mode', new_mode, 'resolved', resolve, 'assigned', assign));
end $$;

create function private.relay_admin_tickets(wanted text) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  return coalesce((select jsonb_agg(jsonb_build_object('id', k.id, 'number', k.number, 'user', k.user_id,
      'username', p.username, 'name', p.display_name, 'kind', k.kind, 'body', k.body, 'status', k.status,
      'created', k.created_at, 'updated', k.updated_at) order by k.created_at desc)
    from private.relay_tickets k join public.profiles p on p.id = k.user_id
    where wanted is null or k.status = wanted), '[]');
end $$;

create function private.relay_admin_ticket_status(ticket uuid, new_status text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
  k private.relay_tickets;
begin
  if new_status not in ('open', 'answered', 'closed') then raise exception 'invalid_status'; end if;
  update private.relay_tickets x set status = new_status, updated_at = now(),
      closed_at = case when new_status = 'closed' then now() end
    where x.id = ticket returning * into k;
  if k.id is null then raise exception 'not_found'; end if;
  perform private.relay_log(admin, 'ticket_' || new_status, k.user_id, null, jsonb_build_object('ticket', k.number));
  if new_status = 'closed' then
    perform private.relay_say(k.user_id, 'Ticket #' || k.number || ' is closed. Thanks for getting in touch!',
      jsonb_build_object('k', 'system', 'ticket', k.number));
  end if;
end $$;

-- Announcements ------------------------------------------------------------------------------------
create table private.relay_announcements (
  id uuid primary key default gen_random_uuid(),
  title text check (char_length(title) <= 120),
  body text not null check (char_length(body) between 1 and 3500),
  category text not null default 'general' check (category in ('general', 'update', 'feature', 'fix', 'security',
    'greeting', 'holiday', 'maintenance', 'service', 'community', 'policy', 'release')),
  image_path text, video_path text,
  link text check (char_length(link) <= 500 and link ~ '^https://\S{3,}$'),
  audience jsonb not null default '{"kind":"all"}',
  pinned boolean not null default false,
  status text not null default 'draft' check (status in ('draft', 'scheduled', 'sending', 'sent', 'archived', 'deleted')),
  send_at timestamptz,
  source text not null default 'admin' check (source in ('admin', 'github')),
  created_by uuid references auth.users (id) on delete set null,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  sent_at timestamptz,
  check (jsonb_typeof(audience) = 'object' and audience ->> 'kind' in ('all', 'verified', 'unverified', 'users'))
);
create index relay_announcements_due on private.relay_announcements (status, send_at);
alter table private.relay_announcements enable row level security;

-- Delivered once per person.
create table private.relay_deliveries (
  announcement_id uuid not null references private.relay_announcements (id) on delete cascade,
  user_id uuid not null references auth.users (id) on delete cascade,
  message_id uuid,
  at timestamptz not null default now(),
  primary key (announcement_id, user_id)
);
create index relay_deliveries_message on private.relay_deliveries (message_id);
alter table private.relay_deliveries enable row level security;

create function private.relay_announcement_payload(a private.relay_announcements) returns jsonb
language sql stable security definer set search_path = '' as $$
  select jsonb_strip_nulls(jsonb_build_object('k', 'announcement', 'id', a.id, 'title', a.title, 'body', a.body,
    'category', a.category, 'image', a.image_path, 'video', a.video_path, 'link', a.link, 'pinned', a.pinned))
$$;
create function private.relay_announcement_words(a private.relay_announcements) returns text
language sql stable security definer set search_path = '' as $$
  select concat_ws(E'\n\n', nullif(a.title, ''), a.body, a.link)
$$;

create function private.relay_audience(a private.relay_announcements) returns setof uuid
language sql stable security definer set search_path = '' as $$
  select u.id from auth.users u join public.profiles p on p.id = u.id
  where u.id <> private.relay_id() and u.email_confirmed_at is not null
    and case a.audience ->> 'kind'
      when 'all' then true
      when 'verified' then p.verified_at is not null
      when 'unverified' then p.verified_at is null
      when 'users' then u.id in (select (jsonb_array_elements_text(a.audience -> 'users'))::uuid)
      else false end
$$;

-- Sends what's due, a batch at a time, never twice to anyone.
create function private.relay_deliver_due(batch int default 500) returns int
language plpgsql security definer set search_path = '' as $$
declare
  a private.relay_announcements;
  target uuid;
  msg uuid;
  n int := 0;
begin
  for a in select x.* from private.relay_announcements x
      where x.status in ('scheduled', 'sending') and coalesce(x.send_at, now()) <= now()
      order by x.send_at nulls first for update skip locked loop
    update private.relay_announcements x set status = 'sending' where x.id = a.id;
    for target in select t from private.relay_audience(a) t
        where not exists (select 1 from private.relay_deliveries d where d.announcement_id = a.id and d.user_id = t)
        limit batch - n loop
      msg := private.relay_say(target, private.relay_announcement_words(a), private.relay_announcement_payload(a));
      insert into private.relay_deliveries (announcement_id, user_id, message_id) values (a.id, target, msg);
      n := n + 1;
    end loop;
    if not exists (select 1 from private.relay_audience(a) t
        where not exists (select 1 from private.relay_deliveries d where d.announcement_id = a.id and d.user_id = t)) then
      update private.relay_announcements x set status = 'sent', sent_at = now() where x.id = a.id;
    end if;
    exit when n >= batch;
  end loop;
  return n;
end $$;

create function private.relay_check_announcement(fields jsonb) returns void
language plpgsql immutable set search_path = '' as $$
begin
  if fields ? 'audience' and (jsonb_typeof(fields -> 'audience') <> 'object'
      or fields -> 'audience' ->> 'kind' not in ('all', 'verified', 'unverified', 'users')
      or (fields -> 'audience' ->> 'kind' = 'users' and (jsonb_typeof(fields -> 'audience' -> 'users') <> 'array'
          or jsonb_array_length(fields -> 'audience' -> 'users') not between 1 and 5000))) then
    raise exception 'invalid_audience';
  end if;
  if (fields ->> 'image') is not null and (fields ->> 'image') !~ '^announcements/[A-Za-z0-9/_.-]{1,200}$' then raise exception 'invalid_file'; end if;
  if (fields ->> 'video') is not null and (fields ->> 'video') !~ '^announcements/[A-Za-z0-9/_.-]{1,200}$' then raise exception 'invalid_file'; end if;
end $$;

-- Create or change an announcement. Changing one already sent changes it in everyone's chat.
create function private.relay_admin_save_announcement(announcement uuid, fields jsonb) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
  a private.relay_announcements;
  d record;
  change bigint;
begin
  perform private.relay_check_announcement(fields);
  if announcement is null then
    if nullif(btrim(coalesce(fields ->> 'body', '')), '') is null then raise exception 'invalid_text'; end if;
    insert into private.relay_announcements (title, body, category, image_path, video_path, link, audience, pinned, created_by)
      values (nullif(btrim(fields ->> 'title'), ''), btrim(fields ->> 'body'), coalesce(fields ->> 'category', 'general'),
        fields ->> 'image', fields ->> 'video', nullif(btrim(fields ->> 'link'), ''),
        coalesce(fields -> 'audience', '{"kind":"all"}'), coalesce((fields ->> 'pinned')::boolean, false), admin)
      returning * into a;
    perform private.relay_log(admin, 'announcement_created', null, null, jsonb_build_object('announcement', a.id));
    return a.id;
  end if;
  update private.relay_announcements x set
      title = case when fields ? 'title' then nullif(btrim(fields ->> 'title'), '') else x.title end,
      body = coalesce(btrim(fields ->> 'body'), x.body),
      category = coalesce(fields ->> 'category', x.category),
      image_path = case when fields ? 'image' then fields ->> 'image' else x.image_path end,
      video_path = case when fields ? 'video' then fields ->> 'video' else x.video_path end,
      link = case when fields ? 'link' then nullif(btrim(fields ->> 'link'), '') else x.link end,
      audience = case when x.status = 'draft' or x.status = 'scheduled' then coalesce(fields -> 'audience', x.audience) else x.audience end,
      pinned = coalesce((fields ->> 'pinned')::boolean, x.pinned),
      updated_at = now()
    where x.id = announcement and x.status <> 'deleted'
    returning * into a;
  if a.id is null then raise exception 'not_found'; end if;
  for d in select dl.message_id, m.conversation_id from private.relay_deliveries dl
      join private.messages m on m.id = dl.message_id
      where dl.announcement_id = a.id and m.deleted_at is null loop
    change := private.next_change(d.conversation_id);
    update private.messages m set text = private.relay_announcement_words(a), media = private.relay_announcement_payload(a),
        edited_at = clock_timestamp(), change_seq = change
      where m.id = d.message_id;
    perform private.hint(d.conversation_id, 'message', change);
  end loop;
  perform private.relay_log(admin, 'announcement_edited', null, null, jsonb_build_object('announcement', a.id));
  return a.id;
end $$;

-- Send now (null) or later.
create function private.relay_admin_send_announcement(announcement uuid, at timestamptz) returns void
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  if at is not null and (at < now() - interval '1 minute' or at > now() + interval '1 year') then raise exception 'invalid_time'; end if;
  update private.relay_announcements x set status = 'scheduled', send_at = coalesce(at, now()), updated_at = now()
    where x.id = announcement and x.status in ('draft', 'scheduled');
  if not found then raise exception 'not_open'; end if;
  perform private.relay_log(admin, case when at is null then 'announcement_sent' else 'announcement_scheduled' end,
    null, null, jsonb_build_object('announcement', announcement, 'at', at));
  if at is null then perform private.relay_deliver_due(); end if;
end $$;

-- Archive keeps it in chats; delete takes it out of them too.
create function private.relay_admin_remove_announcement(announcement uuid, delete_it boolean) returns void
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
  d record;
  change bigint;
begin
  update private.relay_announcements x set status = case when delete_it then 'deleted' else 'archived' end,
      pinned = false, updated_at = now()
    where x.id = announcement and x.status <> 'deleted';
  if not found then raise exception 'not_found'; end if;
  if delete_it then
    for d in select dl.message_id, m.conversation_id from private.relay_deliveries dl
        join private.messages m on m.id = dl.message_id
        where dl.announcement_id = announcement and m.deleted_at is null loop
      change := private.next_change(d.conversation_id);
      update private.messages m set text = null, media = null, edited_at = null, deleted_at = clock_timestamp(),
          change_seq = change
        where m.id = d.message_id;
      perform private.hint(d.conversation_id, 'message', change);
    end loop;
  end if;
  perform private.relay_log(admin, case when delete_it then 'announcement_deleted' else 'announcement_archived' end,
    null, null, jsonb_build_object('announcement', announcement));
end $$;

create function private.relay_admin_announcements() returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  return coalesce((select jsonb_agg(jsonb_build_object('id', a.id, 'title', a.title, 'body', a.body, 'category', a.category,
      'image', a.image_path, 'video', a.video_path, 'link', a.link, 'audience', a.audience, 'pinned', a.pinned,
      'status', a.status, 'sendAt', a.send_at, 'source', a.source, 'created', a.created_at, 'sent', a.sent_at,
      'delivered', (select count(*) from private.relay_deliveries d where d.announcement_id = a.id))
      order by coalesce(a.send_at, a.created_at) desc)
    from private.relay_announcements a where a.status <> 'deleted'), '[]');
end $$;

-- Push choices: announcements and app updates can be quiet. Verification and replies always notify.
create table private.relay_prefs (
  user_id uuid primary key references auth.users (id) on delete cascade,
  announcements boolean not null default true,
  updates boolean not null default true
);
alter table private.relay_prefs enable row level security;

create function private.relay_set_prefs(announcements boolean, updates boolean) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  insert into private.relay_prefs (user_id, announcements, updates) values (uid, coalesce(announcements, true), coalesce(updates, true))
    on conflict (user_id) do update set announcements = coalesce($1, relay_prefs.announcements),
      updates = coalesce($2, relay_prefs.updates);
end $$;

create function private.relay_quiet_push() returns trigger
language plpgsql security definer set search_path = '' as $$
declare
  payload jsonb;
  prefs private.relay_prefs;
begin
  if new.kind <> 'message' or new.payload ->> 'senderId' is distinct from private.relay_id()::text then return new; end if;
  select m.media into payload from private.messages m where m.id = (new.payload ->> 'messageId')::uuid;
  if payload is null or payload ->> 'k' is distinct from 'announcement' then return new; end if;
  select p.* into prefs from private.relay_prefs p where p.user_id = new.recipient_id;
  if prefs.user_id is null then return new; end if;
  if (payload ->> 'category' = 'release' and not prefs.updates) or (payload ->> 'category' <> 'release' and not prefs.announcements) then
    return null;
  end if;
  return new;
end $$;
create trigger relay_quiet_push before insert on private.push_outbox for each row execute function private.relay_quiet_push();

-- GitHub releases: the public repository's latest release, read every 15 minutes. No token is involved. The first
-- release seen is only remembered; each newer one is announced once.
create table private.relay_releases (
  release_id bigint primary key,
  tag text not null,
  url text not null,
  published_at timestamptz,
  announcement_id uuid references private.relay_announcements (id) on delete set null,
  seen_at timestamptz not null default now()
);
create table private.relay_release_requests (request_id bigint primary key, at timestamptz not null default now());
alter table private.relay_releases enable row level security;
alter table private.relay_release_requests enable row level security;

create function private.relay_release_check() returns void
language plpgsql security definer set search_path = '' as $$
declare
  repo text := private.relay_setting('{github_repo}') #>> '{}';
  rid bigint;
begin
  if not private.relay_feature('github') or repo is null or repo !~ '^[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}$' then return; end if;
  select net.http_get(url := 'https://api.github.com/repos/' || repo || '/releases/latest',
    headers := jsonb_build_object('User-Agent', 'relay-release-check', 'Accept', 'application/vnd.github+json'),
    timeout_milliseconds := 10000) into rid;
  insert into private.relay_release_requests (request_id) values (rid);
end $$;

create function private.relay_release_announce(release jsonb) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  rel bigint := (release ->> 'id')::bigint;
  first_one boolean := not exists (select 1 from private.relay_releases);
  notes text := btrim(regexp_replace(coalesce(release ->> 'body', ''), E'\\r', '', 'g'));
  a uuid;
begin
  if rel is null or release ->> 'html_url' !~ '^https://github\.com/' or coalesce((release ->> 'draft')::boolean, false)
      or coalesce((release ->> 'prerelease')::boolean, false) then
    return null;
  end if;
  insert into private.relay_releases (release_id, tag, url, published_at)
    values (rel, release ->> 'tag_name', release ->> 'html_url', (release ->> 'published_at')::timestamptz)
    on conflict (release_id) do nothing;
  if not found or first_one then return null; end if;
  -- Only the first lines of the notes, and never the APK file names.
  notes := left(regexp_replace(notes, E'\\n*Install Relay-[^\\n]*', '', 'g'), 900);
  insert into private.relay_announcements (title, body, category, link, status, send_at, source)
    values (E'\U0001F680 New Relay update: ' || left(coalesce(nullif(release ->> 'name', ''), release ->> 'tag_name'), 80),
      'A new version is now available.' || case when notes <> '' then E'\n\nWhat''s new:\n' || notes else '' end,
      'release', release ->> 'html_url', 'scheduled', now(), 'github')
    returning relay_announcements.id into a;
  update private.relay_releases r set announcement_id = a where r.release_id = rel;
  perform private.relay_log(null, 'release_announced', null, null, jsonb_build_object('tag', release ->> 'tag_name', 'announcement', a));
  return a;
end $$;

create function private.relay_release_collect() returns void
language plpgsql security definer set search_path = '' as $$
declare
  r record;
begin
  for r in select q.request_id, s.status_code, s.content from private.relay_release_requests q
      left join net._http_response s on s.id = q.request_id loop
    if r.status_code = 200 then
      begin
        perform private.relay_release_announce(r.content::jsonb);
      exception when others then
        perform private.relay_log(null, 'release_check_failed', null, null, jsonb_build_object('error', sqlerrm));
      end;
    end if;
    if r.status_code is not null or (select q.at from private.relay_release_requests q where q.request_id = r.request_id) < now() - interval '5 minutes' then
      delete from private.relay_release_requests q where q.request_id = r.request_id;
    end if;
  end loop;
end $$;

-- Overview, settings, FAQ editing, admins, Relay's profile -------------------------------------------
create function private.relay_admin_overview() returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  return jsonb_build_object(
    'users', (select count(*) from auth.users u where u.id <> private.relay_id()),
    'verified', (select count(*) from public.profiles p where p.verified_at is not null),
    'pending', (select count(*) from private.relay_verifications v where v.status = 'pending'),
    'awaitingPayment', (select count(*) from private.relay_verifications v where v.status in ('awaiting_payment', 'needs_more')),
    'rejected', (select count(*) from private.relay_verifications v where v.status = 'rejected'),
    'waiting', (select count(*) from private.relay_threads t where t.needs_admin),
    'openTickets', (select count(*) from private.relay_tickets k where k.status <> 'closed'),
    'role', (select a.role from private.relay_admins a where a.user_id = admin),
    'announcements', coalesce((select jsonb_agg(jsonb_build_object('id', a.id, 'title', coalesce(a.title, left(a.body, 60)),
        'status', a.status, 'at', coalesce(a.sent_at, a.send_at, a.created_at)) order by a.created_at desc)
      from (select * from private.relay_announcements x where x.status <> 'deleted' order by x.created_at desc limit 5) a), '[]'),
    'activity', coalesce((select jsonb_agg(jsonb_build_object('at', l.at, 'action', l.action,
        'by', coalesce(ap.display_name, ap.username, 'Relay'), 'who', coalesce(tp.display_name, tp.username)) order by l.at desc)
      from (select * from private.relay_audit x order by x.at desc limit 15) l
      left join public.profiles ap on ap.id = l.actor left join public.profiles tp on tp.id = l.target_user), '[]'));
end $$;

create function private.relay_admin_settings() returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  return (select s.data || jsonb_build_object('updatedAt', s.updated_at,
    'relayBio', (select p.bio from public.profiles p where p.id = private.relay_id()),
    'relayAvatar', (select p.avatar_path from public.profiles p where p.id = private.relay_id()))
    from private.relay_settings s);
end $$;

-- Changes only the keys given, each checked.
create function private.relay_admin_save_settings(patch jsonb) returns void
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
  k text;
  merged jsonb;
begin
  if jsonb_typeof(patch) <> 'object' then raise exception 'invalid_settings'; end if;
  for k in select jsonb_object_keys(patch) loop
    if k not in ('fee', 'currency', 'payment_method', 'payment_note', 'qr_path', 'requirements', 'wait_minutes',
        'allow_resubmit', 'github_repo', 'features', 'texts') then
      raise exception 'invalid_settings';
    end if;
  end loop;
  if patch ? 'fee' and patch -> 'fee' <> 'null' and (jsonb_typeof(patch -> 'fee') <> 'number'
      or (patch ->> 'fee')::numeric <= 0 or (patch ->> 'fee')::numeric >= 1000000) then raise exception 'invalid_fee'; end if;
  if patch ? 'currency' and coalesce(patch ->> 'currency', '') !~ '^[A-Z]{3}$' then raise exception 'invalid_settings'; end if;
  if patch ? 'payment_method' and char_length(coalesce(patch ->> 'payment_method', '')) not between 1 and 40 then raise exception 'invalid_settings'; end if;
  if patch ? 'payment_note' and char_length(coalesce(patch ->> 'payment_note', '')) > 500 then raise exception 'invalid_settings'; end if;
  if patch ? 'qr_path' and patch -> 'qr_path' <> 'null' and (patch ->> 'qr_path') !~ '^settings/[A-Za-z0-9/_.-]{1,200}$' then
    raise exception 'invalid_file';
  end if;
  if patch ? 'requirements' and (jsonb_typeof(patch -> 'requirements') <> 'array' or jsonb_array_length(patch -> 'requirements') > 10
      or exists (select 1 from jsonb_array_elements(patch -> 'requirements') e
                 where jsonb_typeof(e) <> 'string' or char_length(e #>> '{}') not between 1 and 200)) then
    raise exception 'invalid_settings';
  end if;
  if patch ? 'wait_minutes' and (jsonb_typeof(patch -> 'wait_minutes') <> 'number'
      or (patch ->> 'wait_minutes')::numeric not between 5 and 10080) then raise exception 'invalid_settings'; end if;
  if patch ? 'allow_resubmit' and jsonb_typeof(patch -> 'allow_resubmit') <> 'boolean' then raise exception 'invalid_settings'; end if;
  if patch ? 'github_repo' and coalesce(patch ->> 'github_repo', '') !~ '^[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}$' then
    raise exception 'invalid_settings';
  end if;
  if patch ? 'features' and (jsonb_typeof(patch -> 'features') <> 'object' or exists (
      select 1 from jsonb_each(patch -> 'features') e where e.key not in ('auto_replies', 'faq', 'verification', 'tickets', 'welcome', 'github')
        or jsonb_typeof(e.value) <> 'boolean')) then
    raise exception 'invalid_settings';
  end if;
  if patch ? 'texts' and (jsonb_typeof(patch -> 'texts') <> 'object' or exists (
      select 1 from jsonb_each(patch -> 'texts') e where e.key not in ('verify_intro', 'received', 'still_waiting', 'approved',
          'rejected', 'more_info', 'not_open', 'unknown', 'human', 'menu')
        or jsonb_typeof(e.value) <> 'string' or char_length(e.value #>> '{}') not between 1 and 1000)) then
    raise exception 'invalid_settings';
  end if;
  select s.data || (patch - 'features' - 'texts')
      || jsonb_build_object('features', (s.data -> 'features') || coalesce(patch -> 'features', '{}'),
                            'texts', (s.data -> 'texts') || coalesce(patch -> 'texts', '{}'))
    into merged from private.relay_settings s;
  update private.relay_settings s set data = merged, updated_at = now(), updated_by = admin;
  perform private.relay_log(admin, 'settings', null, null, patch - 'texts');
end $$;

create function private.relay_admin_profile(bio text, avatar text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  if char_length(bio) > 160 then raise exception 'invalid_bio'; end if;
  if avatar is not null and avatar !~ '^7e1a7000-0000-4000-8000-000000000001/[A-Za-z0-9_.-]{1,100}$' then raise exception 'invalid_file'; end if;
  update public.profiles p set bio = coalesce(relay_admin_profile.bio, p.bio), avatar_path = coalesce(relay_admin_profile.avatar, p.avatar_path),
      updated_at = now()
    where p.id = private.relay_id();
  perform private.relay_log(admin, 'relay_profile', null, null, jsonb_build_object('bio', bio, 'avatar', avatar));
end $$;

create function private.relay_admin_faq() returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  return jsonb_build_object(
    'categories', coalesce((select jsonb_agg(jsonb_build_object('id', c.id, 'name', c.name, 'position', c.position)
      order by c.position, c.name) from private.relay_faq_categories c), '[]'),
    'entries', coalesce((select jsonb_agg(jsonb_build_object('id', f.id, 'category', f.category_id, 'question', f.question,
      'answer', f.answer, 'keywords', to_jsonb(f.keywords), 'published', f.published, 'position', f.position, 'hits', f.hits)
      order by f.position, f.question) from private.relay_faq f), '[]'));
end $$;

create function private.relay_admin_save_faq(entry uuid, category uuid, q text, a text, words text[], shown boolean, place int)
returns uuid language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
  result uuid;
begin
  if char_length(btrim(coalesce(q, ''))) not between 3 and 200 or char_length(btrim(coalesce(a, ''))) not between 1 and 3000
      or cardinality(words) > 30 then
    raise exception 'invalid_faq';
  end if;
  if entry is null then
    insert into private.relay_faq (category_id, question, answer, keywords, published, position, updated_by)
      values (category, btrim(q), btrim(a), coalesce(words, '{}'), coalesce(shown, true), coalesce(place, 0), admin)
      returning id into result;
  else
    update private.relay_faq f set category_id = category, question = btrim(q), answer = btrim(a),
        keywords = coalesce(words, f.keywords), published = coalesce(shown, f.published), position = coalesce(place, f.position),
        updated_at = now(), updated_by = admin
      where f.id = entry returning id into result;
    if result is null then raise exception 'not_found'; end if;
  end if;
  perform private.relay_log(admin, 'faq_saved', null, null, jsonb_build_object('faq', result, 'question', btrim(q)));
  return result;
end $$;

create function private.relay_admin_delete_faq(entry uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  delete from private.relay_faq f where f.id = entry;
  if not found then raise exception 'not_found'; end if;
  perform private.relay_log(admin, 'faq_deleted', null, null, jsonb_build_object('faq', entry));
end $$;

create function private.relay_admin_save_category(category uuid, label text, place int) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
  result uuid;
begin
  if char_length(btrim(coalesce(label, ''))) not between 1 and 60 then raise exception 'invalid_faq'; end if;
  if category is null then
    insert into private.relay_faq_categories (name, position) values (btrim(label), coalesce(place, 0)) returning id into result;
  else
    update private.relay_faq_categories c set name = btrim(label), position = coalesce(place, c.position)
      where c.id = category returning id into result;
    if result is null then raise exception 'not_found'; end if;
  end if;
  perform private.relay_log(admin, 'faq_category_saved', null, null, jsonb_build_object('category', result, 'name', btrim(label)));
  return result;
exception when unique_violation then raise exception 'name_taken';
end $$;

create function private.relay_admin_delete_category(category uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  delete from private.relay_faq_categories c where c.id = category;
  if not found then raise exception 'not_found'; end if;
  perform private.relay_log(admin, 'faq_category_deleted', null, null, jsonb_build_object('category', category));
end $$;

create function private.relay_admin_admins() returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  return coalesce((select jsonb_agg(jsonb_build_object('user', a.user_id, 'username', p.username, 'name', p.display_name,
      'role', a.role, 'added', a.added_at) order by a.added_at)
    from private.relay_admins a join public.profiles p on p.id = a.user_id), '[]');
end $$;

-- Owners add and remove admins, by username. The last owner stays.
create function private.relay_admin_set_admin(name text, new_role text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  owner uuid := private.require_relay_admin(true);
  target uuid := (select p.id from public.profiles p where p.username = lower(btrim(name)));
begin
  if target is null or target = private.relay_id() then raise exception 'not_found'; end if;
  if new_role is null then
    if target = owner and (select count(*) from private.relay_admins a where a.role = 'owner') = 1 then raise exception 'last_owner'; end if;
    delete from private.relay_admins a where a.user_id = target;
  elsif new_role in ('owner', 'admin') then
    if target = owner and new_role = 'admin' and (select count(*) from private.relay_admins a where a.role = 'owner') = 1 then
      raise exception 'last_owner';
    end if;
    insert into private.relay_admins (user_id, role, added_by) values (target, new_role, owner)
      on conflict (user_id) do update set role = excluded.role;
  else
    raise exception 'invalid_role';
  end if;
  perform private.relay_log(owner, 'admin_' || coalesce(new_role, 'removed'), target, null);
end $$;

-- What the app needs to know about Relay, for the person asking.
create or replace function private.relay_info() returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  v private.relay_verifications;
begin
  select x.* into v from private.relay_verifications x where x.user_id = uid order by x.created_at desc limit 1;
  return jsonb_build_object('relay', private.relay_id(),
    'conversation', (select t.conversation_id from private.relay_threads t where t.user_id = uid),
    'verified', (select p.verified_at is not null from public.profiles p where p.id = uid),
    'admin', private.is_relay_admin(uid),
    'verificationOpen', private.verification_open(),
    'request', case when v.id is null then null else jsonb_build_object('id', v.id, 'status', v.status, 'reason', v.reason) end,
    'pinned', (select d.message_id from private.relay_deliveries d join private.relay_announcements a on a.id = d.announcement_id
               where d.user_id = uid and a.pinned and a.status = 'sent' order by a.sent_at desc limit 1),
    'prefs', coalesce((select jsonb_build_object('announcements', p.announcements, 'updates', p.updates)
                       from private.relay_prefs p where p.user_id = uid), '{"announcements":true,"updates":true}'));
end $$;

-- Welcome only while it's switched on.
create or replace function private.relay_welcome(uid uuid) returns void
language plpgsql security definer set search_path = '' as $$
begin
  perform private.relay_chat(uid);
  update private.relay_threads t set welcomed_at = now() where t.user_id = uid and t.welcomed_at is null;
  if not found or not coalesce(private.relay_feature('welcome'), true) then return; end if;
  perform private.relay_say(uid,
    E'Welcome to Relay! \U0001F44B\nThis is the official Relay account. Here you get app updates and announcements, answers to questions, and account verification.\nAsk me anything, or type "help".',
    jsonb_build_object('k', 'system', 'card', 'welcome', 'chips', jsonb_build_array('Get verified', 'Talk to a person')));
end $$;

-- Every minute: announcements due, waiting messages, release answers. Every 15 minutes: ask GitHub.
create function private.relay_tick() returns void
language plpgsql security definer set search_path = '' as $$
begin
  begin perform private.relay_release_collect(); exception when others then raise warning 'relay releases: %', sqlerrm; end;
  begin perform private.relay_deliver_due(); exception when others then raise warning 'relay announcements: %', sqlerrm; end;
  begin perform private.relay_waiting_notices(); exception when others then raise warning 'relay waiting: %', sqlerrm; end;
end $$;
select cron.schedule('relay-tick', '* * * * *', $$ select private.relay_tick() $$);
select cron.schedule('relay-releases', '*/15 * * * *', $$ select private.relay_release_check() $$);

-- Public entry points --------------------------------------------------------------------------------
create function public.relay_verify() returns void language sql security invoker set search_path = '' as $$ select private.relay_verify() $$;
create function public.relay_submit_receipt(request_id uuid, file_path text, transaction_id text default null,
    amount numeric default null, note text default null) returns void
  language sql security invoker set search_path = '' as $$ select private.relay_submit_receipt(request_id, file_path, transaction_id, amount, note) $$;
create function public.relay_cancel_verification(request_id uuid) returns void
  language sql security invoker set search_path = '' as $$ select private.relay_cancel_verification(request_id) $$;
create function public.relay_set_prefs(announcements boolean default null, updates boolean default null) returns void
  language sql security invoker set search_path = '' as $$ select private.relay_set_prefs(announcements, updates) $$;
create function public.relay_admin_overview() returns jsonb
  language sql stable security invoker set search_path = '' as $$ select private.relay_admin_overview() $$;
create function public.relay_admin_verifications(status text default null) returns jsonb
  language sql stable security invoker set search_path = '' as $$ select private.relay_admin_verifications(status) $$;
create function public.relay_admin_history(user_id uuid) returns jsonb
  language sql stable security invoker set search_path = '' as $$ select private.relay_admin_history(user_id) $$;
create function public.relay_admin_decide(request_id uuid, decision text, reason text default null) returns void
  language sql security invoker set search_path = '' as $$ select private.relay_admin_decide(request_id, decision, reason) $$;
create function public.relay_admin_set_verified(user_id uuid, verified boolean, reason text default null) returns void
  language sql security invoker set search_path = '' as $$ select private.relay_admin_set_verified(user_id, verified, reason) $$;
create function public.relay_admin_note(request_id uuid default null, user_id uuid default null, note text default null) returns void
  language sql security invoker set search_path = '' as $$ select private.relay_admin_note(request_id, user_id, note) $$;
create function public.relay_admin_inbox(filter text default 'waiting') returns jsonb
  language sql stable security invoker set search_path = '' as $$ select private.relay_admin_inbox(filter) $$;
create function public.relay_admin_thread(user_id uuid, before_seq bigint default null, max_rows int default 50) returns jsonb
  language sql stable security invoker set search_path = '' as $$ select private.relay_admin_thread(user_id, before_seq, max_rows) $$;
create function public.relay_admin_reply(user_id uuid, body text) returns uuid
  language sql security invoker set search_path = '' as $$ select private.relay_admin_reply(user_id, body) $$;
create function public.relay_admin_thread_state(user_id uuid, mode text default null, resolve boolean default false,
    assign_to uuid default null) returns void
  language sql security invoker set search_path = '' as $$ select private.relay_admin_thread_state(user_id, mode, resolve, assign_to) $$;
create function public.relay_admin_tickets(status text default null) returns jsonb
  language sql stable security invoker set search_path = '' as $$ select private.relay_admin_tickets(status) $$;
create function public.relay_admin_ticket_status(ticket_id uuid, status text) returns void
  language sql security invoker set search_path = '' as $$ select private.relay_admin_ticket_status(ticket_id, status) $$;
create function public.relay_admin_announcements() returns jsonb
  language sql stable security invoker set search_path = '' as $$ select private.relay_admin_announcements() $$;
create function public.relay_admin_save_announcement(announcement_id uuid, fields jsonb) returns uuid
  language sql security invoker set search_path = '' as $$ select private.relay_admin_save_announcement(announcement_id, fields) $$;
create function public.relay_admin_send_announcement(announcement_id uuid, send_at timestamptz default null) returns void
  language sql security invoker set search_path = '' as $$ select private.relay_admin_send_announcement(announcement_id, send_at) $$;
create function public.relay_admin_remove_announcement(announcement_id uuid, delete_it boolean default false) returns void
  language sql security invoker set search_path = '' as $$ select private.relay_admin_remove_announcement(announcement_id, delete_it) $$;
create function public.relay_admin_settings() returns jsonb
  language sql stable security invoker set search_path = '' as $$ select private.relay_admin_settings() $$;
create function public.relay_admin_save_settings(patch jsonb) returns void
  language sql security invoker set search_path = '' as $$ select private.relay_admin_save_settings(patch) $$;
create function public.relay_admin_profile(bio text default null, avatar_path text default null) returns void
  language sql security invoker set search_path = '' as $$ select private.relay_admin_profile(bio, avatar_path) $$;
create function public.relay_admin_faq() returns jsonb
  language sql stable security invoker set search_path = '' as $$ select private.relay_admin_faq() $$;
create function public.relay_admin_save_faq(faq_id uuid, category_id uuid, question text, answer text,
    keywords text[] default '{}', published boolean default true, sort_order int default 0) returns uuid
  language sql security invoker set search_path = '' as $$
    select private.relay_admin_save_faq(faq_id, category_id, question, answer, keywords, published, sort_order) $$;
create function public.relay_admin_delete_faq(faq_id uuid) returns void
  language sql security invoker set search_path = '' as $$ select private.relay_admin_delete_faq(faq_id) $$;
create function public.relay_admin_save_category(category_id uuid, name text, sort_order int default 0) returns uuid
  language sql security invoker set search_path = '' as $$ select private.relay_admin_save_category(category_id, name, sort_order) $$;
create function public.relay_admin_delete_category(category_id uuid) returns void
  language sql security invoker set search_path = '' as $$ select private.relay_admin_delete_category(category_id) $$;
create function public.relay_admin_admins() returns jsonb
  language sql stable security invoker set search_path = '' as $$ select private.relay_admin_admins() $$;
create function public.relay_admin_set_admin(username text, role text default null) returns void
  language sql security invoker set search_path = '' as $$ select private.relay_admin_set_admin(username, role) $$;

-- Only the entry points above, and the storage policy checks, are callable by signed-in people.
do $$
declare
  f record;
begin
  for f in select p.oid::regprocedure as sig from pg_proc p join pg_namespace n on n.oid = p.pronamespace
      where n.nspname in ('private', 'public') and p.proname like 'relay\_%' or (n.nspname = 'private' and p.proname in
        ('is_relay_admin', 'require_relay_admin', 'verification_open', 'may_upload_receipt', 'is_relay_admin_now')) loop
    execute format('revoke execute on function %s from public, anon, authenticated', f.sig);
  end loop;
  for f in select p.oid::regprocedure as sig from pg_proc p join pg_namespace n on n.oid = p.pronamespace
      where (n.nspname = 'public' and p.proname like 'relay\_%')
         or (n.nspname = 'private' and p.proname in ('relay_info', 'relay_verify', 'relay_submit_receipt',
              'relay_cancel_verification', 'relay_set_prefs', 'may_upload_receipt', 'is_relay_admin_now')
             or (n.nspname = 'private' and p.proname like 'relay\_admin\_%')) loop
    execute format('grant execute on function %s to authenticated', f.sig);
  end loop;
end $$;
