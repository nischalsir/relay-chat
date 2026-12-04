-- Allow changing an existing username once every 15 days, enforced server-side.
alter table public.profiles
  add column if not exists username_changed_at timestamptz;

create or replace function private.claim_username(wanted text)
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  clean text := lower(btrim(wanted));
  cur_username text;
  cur_changed_at timestamptz;
begin
  if clean is null or clean !~ '^[a-z0-9_]{3,20}$' then
    raise exception 'invalid_username';
  end if;

  select p.username, p.username_changed_at
    into cur_username, cur_changed_at
    from public.profiles p
    where p.id = uid
    for update;

  if cur_username is not null and cur_username = clean then
    return;
  end if;

  if cur_username is not null
     and cur_changed_at is not null
     and cur_changed_at > now() - interval '15 days' then
    raise exception 'username_cooldown';
  end if;

  perform private.check_rate(uid, 'claim_username', 5, interval '1 day');

  update public.profiles p
    set username = clean,
        username_changed_at = case
          when cur_username is not null then now()
          else p.username_changed_at
        end,
        display_name = case when p.display_name = '' then clean else p.display_name end,
        updated_at = now()
    where p.id = uid;
exception when unique_violation then
  raise exception 'username_taken';
end $function$;
