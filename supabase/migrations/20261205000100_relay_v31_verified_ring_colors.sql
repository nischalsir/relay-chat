-- Relay v31: Verified people choose the colour of their glow ring, and everyone sees it.
-- Kept beside get_badges (not in badge_card) so older app versions keep working unchanged.

create table if not exists private.verified_rings (
  user_id uuid primary key references auth.users (id) on delete cascade,
  ring text not null,
  updated_at timestamptz not null default now()
);
alter table private.verified_rings enable row level security;

create or replace function private.set_ring(p_ring text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  uid uuid := private.require_user();
begin
  if p_ring is null or p_ring not in ('blue', 'gold', 'rose', 'emerald', 'sunset', 'violet', 'rainbow', 'mono') then
    raise exception 'bad_ring';
  end if;
  if not private.is_verified_active(uid) then
    raise exception 'not_verified';
  end if;
  insert into private.verified_rings (user_id, ring)
  values (uid, p_ring)
  on conflict (user_id) do update set ring = excluded.ring, updated_at = now();
end $$;

create or replace function private.get_rings(ids uuid[])
returns table (user_id uuid, ring text)
language plpgsql
stable
security definer
set search_path = ''
as $$
begin
  perform private.require_user();
  if cardinality(ids) > 500 then
    raise exception 'too_many';
  end if;
  return query
    select r.user_id, r.ring
    from private.verified_rings r
    where r.user_id = any (ids)
      and private.is_verified_active(r.user_id);
end $$;

create or replace function public.relay_set_ring(p_ring text)
returns void
language sql
set search_path = ''
as $$ select private.set_ring(p_ring) $$;

create or replace function public.get_rings(ids uuid[])
returns table (user_id uuid, ring text)
language sql
stable
set search_path = ''
as $$ select * from private.get_rings(ids) $$;

revoke all on function private.set_ring(text) from public, anon;
revoke all on function private.get_rings(uuid[]) from public, anon;
revoke all on function public.relay_set_ring(text) from public, anon;
revoke all on function public.get_rings(uuid[]) from public, anon;
grant execute on function private.set_ring(text) to authenticated;
grant execute on function private.get_rings(uuid[]) to authenticated;
grant execute on function public.relay_set_ring(text) to authenticated;
grant execute on function public.get_rings(uuid[]) to authenticated;
