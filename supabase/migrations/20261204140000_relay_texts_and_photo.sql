-- Two fixes to the Relay admin tools.
--
-- 1. "Leave one empty to use the built-in words" did nothing: the built-in words lived only in the settings row, and a
--    save merged the new texts over the old ones, so an emptied text kept its last wording. Now the built-in words
--    live in a function, an empty or missing text falls back to them, and a save can send null to clear one.
-- 2. Each new photo for Relay left the old one behind in Storage. Admins may now see Relay's photo folder and remove
--    every photo in it except the one Relay is using.

create function private.relay_default_text(name text) returns text
language sql immutable set search_path = '' as $$
  select case name
    when 'verify_intro' then E'Welcome to account verification!\nI''ll guide you through the verification process.\nPlease review the verification requirements and payment instructions below.'
    when 'received' then E'Your verification request has been received successfully!\nYour payment receipt is now awaiting review.\nVerification may take up to {wait}. We''ll send you another message as soon as your request has been reviewed.\nThank you for your patience!'
    when 'still_waiting' then E'Your verification request is still being reviewed. It''s taking longer than usual, sorry about the wait. We''ll message you here as soon as it''s done.'
    when 'approved' then E'Congratulations! \U0001F389\nYour account has been successfully verified!\nYour official verified badge is now active.\nThank you for being part of our community!'
    when 'rejected' then E'Your verification request wasn''t approved.\nReason: {reason}'
    when 'more_info' then E'We need a little more to check your payment: {reason}\nPlease send another receipt.'
    when 'not_open' then 'Verification isn''t open yet. We''ll announce it here when it is.'
    when 'unknown' then 'I don''t know the answer to that yet. I''ve passed your question to the Relay team, and someone will reply here.'
    when 'human' then 'Okay. Someone from the Relay team will reply here. It can take a while.'
    when 'menu' then 'Here''s what I can help with. Tap one, or just ask a question.'
  end
$$;

create or replace function private.relay_text(name text) returns text
language sql stable security definer set search_path = '' as $$
  select coalesce(nullif(s.data -> 'texts' ->> name, ''), private.relay_default_text(name), '') from private.relay_settings s
$$;

create or replace function private.relay_admin_save_settings(patch jsonb) returns void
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
  -- A text set to null goes back to the built-in words.
  if patch ? 'texts' and (jsonb_typeof(patch -> 'texts') <> 'object' or exists (
      select 1 from jsonb_each(patch -> 'texts') e where e.key not in ('verify_intro', 'received', 'still_waiting', 'approved',
          'rejected', 'more_info', 'not_open', 'unknown', 'human', 'menu')
        or jsonb_typeof(e.value) not in ('string', 'null')
        or (jsonb_typeof(e.value) = 'string' and char_length(e.value #>> '{}') not between 1 and 1000))) then
    raise exception 'invalid_settings';
  end if;
  select s.data || (patch - 'features' - 'texts')
      || jsonb_build_object('features', (s.data -> 'features') || coalesce(patch -> 'features', '{}'),
                            'texts', jsonb_strip_nulls(coalesce(s.data -> 'texts', '{}') || coalesce(patch -> 'texts', '{}')))
    into merged from private.relay_settings s;
  update private.relay_settings s set data = merged, updated_at = now(), updated_by = admin where s.id;
  perform private.relay_log(admin, 'settings', null, null, patch - 'texts');
end $$;

-- Relay's photo now, for the storage policy below.
create function private.relay_photo_now() returns text
language sql stable security definer set search_path = '' as $$
  select p.avatar_path from public.profiles p where p.id = private.relay_id()
$$;

revoke execute on function private.relay_default_text(text) from public, anon, authenticated;
revoke execute on function private.relay_photo_now() from public, anon;
grant execute on function private.relay_photo_now() to authenticated;

create policy "admins see relay photos" on storage.objects for select to authenticated
  using (bucket_id = 'avatars' and (storage.foldername(name))[1] = '7e1a7000-0000-4000-8000-000000000001'
    and private.is_relay_admin_now());
create policy "admins remove old relay photos" on storage.objects for delete to authenticated
  using (bucket_id = 'avatars' and (storage.foldername(name))[1] = '7e1a7000-0000-4000-8000-000000000001'
    and private.is_relay_admin_now() and name is distinct from private.relay_photo_now());
