-- Relay v36: content packs. Sticker, wallpaper and chat-theme packs the Relay team publishes from Relay admin;
-- phones download them inside the app, with no app update. Files live in relay-files under packs/<pack id>/,
-- which signed-in people may read and only Relay admins may change (existing storage policies).
--
-- items, by kind:
--   stickers, wallpapers: [{"path": "packs/<id>/<name>.webp", "size": <bytes>}, ...]
--   themes:               [{"id": "dashain", "name": "Dashain", "from": "#RRGGBB", "to": "#RRGGBB", "text": "#RRGGBB"}, ...]
-- version goes up whenever the items change, so phones that have the pack fetch the new one by themselves.

create table private.relay_packs (
  id uuid primary key,
  kind text not null check (kind in ('stickers', 'wallpapers', 'themes')),
  name text not null check (char_length(name) between 1 and 40),
  description text not null default '' check (char_length(description) <= 160),
  verified_only boolean not null default false,
  published boolean not null default false,
  version int not null default 1,
  items jsonb not null default '[]'::jsonb,
  size_bytes bigint not null default 0,
  position int not null default 0,
  created_by uuid,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
alter table private.relay_packs enable row level security;

-- Every item well formed, and files only inside this pack's own folder.
create function private.relay_pack_items_ok(pack_id uuid, kind text, items jsonb) returns boolean
language sql immutable set search_path = '' as $$
  select jsonb_typeof(items) = 'array'
    and jsonb_array_length(items) between 1 and 60
    and not exists (
      select 1 from jsonb_array_elements(items) i
      where jsonb_typeof(i) <> 'object' or case
        when kind = 'themes' then not (
          coalesce(i ->> 'id', '') ~ '^[a-z0-9_-]{1,24}$'
          and char_length(coalesce(i ->> 'name', '')) between 1 and 24
          and coalesce(i ->> 'from', '') ~ '^#[0-9A-Fa-f]{6}$'
          and coalesce(i ->> 'to', '') ~ '^#[0-9A-Fa-f]{6}$'
          and coalesce(i ->> 'text', '') ~ '^#[0-9A-Fa-f]{6}$')
        else not (
          coalesce(i ->> 'path', '') ~ ('^packs/' || pack_id::text || '/[A-Za-z0-9_-]{1,64}\.(webp|png|jpg|gif)$')
          and coalesce(i ->> 'size', '') ~ '^[0-9]{1,9}$'
          and (i ->> 'size')::bigint <= 10 * 1024 * 1024)
      end)
    and (kind <> 'themes' or (select count(distinct i ->> 'id') from jsonb_array_elements(items) i) = jsonb_array_length(items))
$$;

create function private.relay_pack_json(p private.relay_packs, admin boolean) returns jsonb
language sql stable set search_path = '' as $$
  select jsonb_build_object(
    'id', p.id, 'kind', p.kind, 'name', p.name, 'description', p.description,
    'verifiedOnly', p.verified_only, 'version', p.version, 'items', p.items, 'size', p.size_bytes,
    'updatedAt', p.updated_at
  ) || case when admin then jsonb_build_object('published', p.published) else '{}'::jsonb end
$$;

-- Published packs, for everyone signed in.
create function public.relay_packs() returns jsonb
language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_user();
  return coalesce((select jsonb_agg(private.relay_pack_json(p, false) order by p.position, p.created_at desc)
    from private.relay_packs p where p.published), '[]'::jsonb);
end $$;

create function public.relay_admin_packs() returns jsonb
language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_relay_admin();
  return coalesce((select jsonb_agg(private.relay_pack_json(p, true) order by p.position, p.created_at desc)
    from private.relay_packs p), '[]'::jsonb);
end $$;

-- New when pack_id is new (the phone makes the id first, so its files can go in the pack's folder). Returns the version.
create function public.relay_admin_save_pack(pack_id uuid, kind text, name text, description text,
    verified_only boolean, items jsonb) returns int
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
  old private.relay_packs;
  total bigint;
  v int;
begin
  if pack_id is null then raise exception 'invalid_input'; end if;
  if kind not in ('stickers', 'wallpapers', 'themes') then raise exception 'invalid_input'; end if;
  name := btrim(coalesce(name, ''));
  description := btrim(coalesce(description, ''));
  if char_length(name) not between 1 and 40 or char_length(description) > 160 then raise exception 'invalid_input'; end if;
  if not private.relay_pack_items_ok(pack_id, kind, items) then raise exception 'invalid_input'; end if;
  total := case when kind = 'themes' then 0
    else (select coalesce(sum((i ->> 'size')::bigint), 0) from jsonb_array_elements(items) i) end;

  select p.* into old from private.relay_packs p where p.id = pack_id for update;
  if old.id is null then
    insert into private.relay_packs (id, kind, name, description, verified_only, items, size_bytes, created_by)
    values (pack_id, kind, name, description, coalesce(verified_only, false), items, total, admin);
    v := 1;
  else
    if old.kind <> kind then raise exception 'invalid_input'; end if;
    v := old.version + case when old.items is distinct from items then 1 else 0 end;
    update private.relay_packs p
       set name = relay_admin_save_pack.name, description = relay_admin_save_pack.description,
           verified_only = coalesce(relay_admin_save_pack.verified_only, false),
           items = relay_admin_save_pack.items, size_bytes = total, version = v, updated_at = now()
     where p.id = pack_id;
  end if;
  perform private.relay_log(admin, 'pack_saved', null, null, jsonb_build_object('pack', pack_id, 'name', name, 'version', v));
  return v;
end $$;

create function public.relay_admin_publish_pack(pack_id uuid, publish boolean) returns void
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  update private.relay_packs p set published = coalesce(publish, false), updated_at = now() where p.id = pack_id;
  if not found then raise exception 'not_found'; end if;
  perform private.relay_log(admin, case when publish then 'pack_published' else 'pack_unpublished' end, null, null,
    jsonb_build_object('pack', pack_id));
end $$;

-- The phone removes the pack's files from storage afterwards.
create function public.relay_admin_delete_pack(pack_id uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  delete from private.relay_packs p where p.id = pack_id;
  if not found then raise exception 'not_found'; end if;
  perform private.relay_log(admin, 'pack_deleted', null, null, jsonb_build_object('pack', pack_id));
end $$;

revoke all on function private.relay_pack_items_ok(uuid, text, jsonb) from public, anon, authenticated;
revoke all on function private.relay_pack_json(private.relay_packs, boolean) from public, anon, authenticated;
revoke all on function public.relay_packs() from public, anon;
revoke all on function public.relay_admin_packs() from public, anon;
revoke all on function public.relay_admin_save_pack(uuid, text, text, text, boolean, jsonb) from public, anon;
revoke all on function public.relay_admin_publish_pack(uuid, boolean) from public, anon;
revoke all on function public.relay_admin_delete_pack(uuid) from public, anon;
grant execute on function public.relay_packs() to authenticated;
grant execute on function public.relay_admin_packs() to authenticated;
grant execute on function public.relay_admin_save_pack(uuid, text, text, text, boolean, jsonb) to authenticated;
grant execute on function public.relay_admin_publish_pack(uuid, boolean) to authenticated;
grant execute on function public.relay_admin_delete_pack(uuid) to authenticated;

-- Event app icons. The icons themselves are built into the app (Android can't download a launcher icon);
-- the Relay team picks which one every phone shows, or none, from Relay admin.
create function public.relay_app_event() returns jsonb
language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_user();
  return jsonb_build_object('icon', (select s.data ->> 'event_icon' from private.relay_settings s limit 1));
end $$;

create function public.relay_admin_set_event_icon(icon text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
begin
  if icon is not null and icon not in ('christmas', 'newyear', 'festival') then raise exception 'invalid_input'; end if;
  update private.relay_settings s
     set data = case when icon is null then s.data - 'event_icon' else s.data || jsonb_build_object('event_icon', icon) end
   where true;
  perform private.relay_log(admin, 'event_icon_set', null, null, jsonb_build_object('icon', icon));
end $$;

revoke all on function public.relay_app_event() from public, anon;
revoke all on function public.relay_admin_set_event_icon(text) from public, anon;
grant execute on function public.relay_app_event() to authenticated;
grant execute on function public.relay_admin_set_event_icon(text) to authenticated;
