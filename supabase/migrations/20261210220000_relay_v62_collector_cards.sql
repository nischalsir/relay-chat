-- Relay v62: nine more profile card designs. The collector cards Ember, Tide and Grove, and six
-- holographic cards: Rainbow, Gold Holo (goldholo), Aurora, Crystal, Neon and Opal. All need Verified, so Mint, Bloom and
-- Pop stay the only three free designs.

alter table public.profiles drop constraint if exists profiles_card_design_check;
alter table public.profiles add constraint profiles_card_design_check
  check (card_design in ('mint', 'bloom', 'pop', 'code', 'gold', 'silver',
                         'ember', 'tide', 'grove', 'rainbow', 'goldholo', 'aurora', 'crystal', 'neon', 'opal'));

create or replace function private.card_design_premium(design text) returns boolean
language sql immutable set search_path = '' as $$
  select design in ('code', 'gold', 'silver', 'ember', 'tide', 'grove', 'rainbow', 'goldholo', 'aurora', 'crystal', 'neon', 'opal')
$$;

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
  if clean not in ('mint', 'bloom', 'pop', 'code', 'gold', 'silver',
                   'ember', 'tide', 'grove', 'rainbow', 'goldholo', 'aurora', 'crystal', 'neon', 'opal') then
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
