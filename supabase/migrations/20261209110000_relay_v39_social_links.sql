-- Relay v39: social links on profiles (Instagram, Facebook, other link), shown on a person's About page.
-- Stored as a jsonb array of {"kind": "instagram"|"facebook"|"other", "value": text}, at most 5.
-- Instagram/Facebook values are usernames; "other" must be an http(s) link, so the app never opens other schemes.

alter table public.profiles add column if not exists social_links jsonb not null default '[]'::jsonb;

create or replace function private.set_social_links(links jsonb) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  clean jsonb := '[]'::jsonb;
  item jsonb;
  k text;
  v text;
begin
  if links is null or jsonb_typeof(links) <> 'array' then
    raise exception 'invalid_links';
  end if;
  if jsonb_array_length(links) > 5 then
    raise exception 'too_many_links';
  end if;
  for item in select value from jsonb_array_elements(links) loop
    if jsonb_typeof(item) <> 'object' then
      raise exception 'invalid_links';
    end if;
    k := item->>'kind';
    v := btrim(coalesce(item->>'value', ''));
    continue when v = '';
    if k in ('instagram', 'facebook') then
      if v !~ '^[A-Za-z0-9._-]{1,60}$' then
        raise exception 'invalid_link';
      end if;
    elsif k = 'other' then
      if length(v) > 200 or v !~* '^https?://[^[:space:]/?#]+[^[:space:]]*$' then
        raise exception 'invalid_link';
      end if;
    else
      raise exception 'invalid_link';
    end if;
    clean := clean || jsonb_build_array(jsonb_build_object('kind', k, 'value', v));
  end loop;
  update public.profiles set social_links = clean, updated_at = now() where id = uid;
end $$;

create or replace function public.set_social_links(links jsonb) returns void
language sql security invoker set search_path = '' as $$ select private.set_social_links(links) $$;

-- get_profile_v2 plus social_links. v2 stays for older apps.
create or replace function private.get_profile_v3(target uuid)
returns table (
  id uuid,
  username text,
  display_name text,
  bio text,
  avatar_path text,
  cover_path text,
  verified_at timestamptz,
  social_links jsonb
)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return query
    select p.id, p.username, p.display_name, p.bio, p.avatar_path, p.cover_path,
           case when p.verified_at is not null and (p.verified_until is null or p.verified_until > now()) then p.verified_at else null end,
           p.social_links
    from public.profiles p
    where p.id = target and p.username is not null
      and (p.id = uid or not private.is_blocked_between(uid, p.id));
end $$;

create or replace function public.get_profile_v3(user_id uuid)
returns table (
  id uuid,
  username text,
  display_name text,
  bio text,
  avatar_path text,
  cover_path text,
  verified_at timestamptz,
  social_links jsonb
)
language sql stable security invoker set search_path = '' as $$ select * from private.get_profile_v3(user_id) $$;

revoke all on function public.set_social_links(jsonb) from public, anon;
revoke all on function private.set_social_links(jsonb) from public, anon;
revoke all on function public.get_profile_v3(uuid) from public, anon;
revoke all on function private.get_profile_v3(uuid) from public, anon;
grant execute on function public.set_social_links(jsonb) to authenticated;
grant execute on function private.set_social_links(jsonb) to authenticated;
grant execute on function public.get_profile_v3(uuid) to authenticated;
grant execute on function private.get_profile_v3(uuid) to authenticated;
