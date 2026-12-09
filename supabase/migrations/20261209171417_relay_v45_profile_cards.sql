-- Relay v45: shareable profile trading cards.
--
-- The card design and whether its public web page may show the card live on the profile row (no new
-- table). Mint, Bloom and Pop are free; Code, Gold and Silver need Verified. A lapsed Verified keeps
-- the saved choice, so renewing brings it back, but everyone sees a free design until then.
--
-- The public page (relay-chat-1fg.pages.dev/u/<username>) reads the card through the profile-card
-- Edge Function, which calls public.profile_card with the service role. Anonymous callers can never
-- reach the profiles table or this function directly.

alter table public.profiles
  add column if not exists card_design text not null default 'mint'
    check (card_design in ('mint', 'bloom', 'pop', 'code', 'gold', 'silver')),
  add column if not exists card_public boolean not null default false;

create or replace function private.card_design_premium(design text) returns boolean
language sql immutable set search_path = '' as $$
  select design in ('code', 'gold', 'silver')
$$;

-- The design everyone sees: the saved one, or Mint while a Verified design is locked.
create or replace function private.card_design_shown(uid uuid, design text) returns text
language sql stable security definer set search_path = '' as $$
  select case
    when private.card_design_premium(design) and not private.is_verified_active(uid) then 'mint'
    else design
  end
$$;

-- design null keeps the saved design (so a lapsed Verified design survives a public on/off change);
-- is_public null keeps the saved setting.
create or replace function private.set_profile_card(design text, is_public boolean) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  clean text := lower(btrim(design));
begin
  if clean is null then
    update public.profiles
      set card_public = coalesce(is_public, card_public), updated_at = now()
      where id = uid;
    return;
  end if;
  if clean not in ('mint', 'bloom', 'pop', 'code', 'gold', 'silver') then
    raise exception 'invalid_card';
  end if;
  if private.card_design_premium(clean) and not private.is_verified_active(uid) then
    raise exception 'verified_required';
  end if;
  update public.profiles
    set card_design = clean,
        card_public = coalesce(is_public, card_public),
        updated_at = now()
    where id = uid;
end $$;

create or replace function public.set_profile_card(design text, is_public boolean) returns void
language sql security invoker set search_path = '' as $$ select private.set_profile_card(design, is_public) $$;

-- What the public card page may show. Nothing at all unless the person turned the public card on.
create or replace function private.profile_card(name text)
returns table (
  username text,
  display_name text,
  avatar_path text,
  design text,
  verified boolean
)
language sql stable security definer set search_path = '' as $$
  select p.username,
         p.display_name,
         p.avatar_path,
         private.card_design_shown(p.id, p.card_design),
         private.is_verified_active(p.id)
  from public.profiles p
  where p.username = lower(btrim(name))
    and p.card_public
    and not p.official
$$;

create or replace function public.profile_card(name text)
returns table (
  username text,
  display_name text,
  avatar_path text,
  design text,
  verified boolean
)
language sql stable security invoker set search_path = '' as $$ select * from private.profile_card(name) $$;

revoke all on function private.card_design_premium(text) from public, anon;
revoke all on function private.card_design_shown(uuid, text) from public, anon;
revoke all on function private.set_profile_card(text, boolean) from public, anon;
revoke all on function public.set_profile_card(text, boolean) from public, anon;
revoke all on function private.profile_card(text) from public, anon, authenticated;
revoke all on function public.profile_card(text) from public, anon, authenticated;

grant execute on function private.card_design_premium(text) to authenticated, service_role;
grant execute on function private.card_design_shown(uuid, text) to authenticated, service_role;
grant execute on function private.set_profile_card(text, boolean) to authenticated;
grant execute on function public.set_profile_card(text, boolean) to authenticated;
grant execute on function private.profile_card(text) to service_role;
grant execute on function public.profile_card(text) to service_role;
