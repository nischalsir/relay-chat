-- Saving Relay's settings failed in production: requests through the API run with Supabase's safe-update guard, which
-- refuses an UPDATE without a WHERE, even on a one-row table. Same function, with the row named.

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
  update private.relay_settings s set data = merged, updated_at = now(), updated_by = admin where s.id;
  perform private.relay_log(admin, 'settings', null, null, patch - 'texts');
end $$;
