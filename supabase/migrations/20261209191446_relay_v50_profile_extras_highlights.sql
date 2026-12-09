-- Relay v50: new perks.
--   Relay Verified: edit a message for an hour instead of 15 minutes; a gradient name style.
--   Everyone: a song on your profile; story highlights (stories kept on your profile, seen by friends).
-- Highlight files are copies the owner's phone uploads into the private "highlights" bucket under
-- <owner>/<highlight>/<item>.<ext>. They are stored like profile photos, not end-to-end encrypted.

-- ---------- Longer edits for Verified ----------

create or replace function private.edit_window(uid uuid) returns interval
language sql stable security definer set search_path = '' as $$
  select case when private.is_verified_active(uid) then interval '1 hour' else interval '15 minutes' end
$$;
revoke all on function private.edit_window(uuid) from public, anon, authenticated;

create or replace function private.edit_message(message uuid, body text)
 returns message_card
 language plpgsql security definer set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
  change bigint;
begin
  if body is null or char_length(btrim(body)) = 0 or char_length(body) > 4000 then raise exception 'invalid_text'; end if;
  if m.sender_id is distinct from uid then raise exception 'not_allowed'; end if;
  perform private.check_can_reach(m.conversation_id, uid);
  change := private.next_change(m.conversation_id);
  -- Checked after the lock, so an unsend cannot slip in between.
  update private.messages x set text = btrim(body), edited_at = clock_timestamp(), change_seq = change
    where x.id = message and x.deleted_at is null and x.type = 'text' and x.sent_at > now() - private.edit_window(uid)
    returning * into m;
  if not found then raise exception 'not_allowed'; end if;
  perform private.hint(m.conversation_id, 'message', change);
  return private.card(m, uid);
end $function$;

create or replace function private.edit_encrypted(message uuid, device integer, envelopes jsonb)
 returns message_card
 language plpgsql security definer set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
  change bigint;
begin
  if m.sender_id is distinct from uid then raise exception 'not_allowed'; end if;
  perform private.check_can_reach(m.conversation_id, uid);
  perform private.check_envelopes(m.conversation_id, uid, device, envelopes);
  change := private.next_change(m.conversation_id);
  update private.messages x set edited_at = clock_timestamp(), change_seq = change
    where x.id = message and x.deleted_at is null and x.type = 'encrypted' and x.sent_at > now() - private.edit_window(uid)
    returning * into m;
  if not found then raise exception 'not_allowed'; end if;
  insert into private.message_envelopes (message_id, user_id, device_id, kind, body)
    select message, (e ->> 'user')::uuid, (e ->> 'device')::int, (e ->> 'kind')::smallint, e ->> 'body'
    from jsonb_array_elements(envelopes) e
    on conflict (message_id, user_id, device_id) do update set kind = excluded.kind, body = excluded.body;
  perform private.hint(m.conversation_id, 'message', change);
  return private.card(m, uid);
end $function$;

-- ---------- Profile song and name style ----------

alter table public.profiles
  add column profile_song jsonb,
  add column name_style text check (name_style in ('aurora', 'sunset', 'ocean', 'gold', 'candy'));
grant select (profile_song, name_style) on public.profiles to authenticated;

-- song: {"title","artist","artwork","preview","start","clip"} or null to remove.
create function private.set_profile_song(song jsonb) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if song is not null and (
      jsonb_typeof(song) <> 'object'
      or char_length(coalesce(song ->> 'title', '')) not between 1 and 120
      or char_length(coalesce(song ->> 'artist', '')) > 120
      or coalesce(song ->> 'preview', '') !~ '^https://\S{3,1000}$'
      or (song ->> 'artwork' is not null and song ->> 'artwork' !~ '^https://\S{3,1000}$')
      or coalesce(song ->> 'start', '0') !~ '^[0-9]{1,8}$'
      or coalesce(song ->> 'clip', '15000') !~ '^[0-9]{4,5}$') then
    raise exception 'invalid_input';
  end if;
  update public.profiles p set profile_song = case when song is null then null else jsonb_build_object(
      'title', song ->> 'title', 'artist', coalesce(song ->> 'artist', ''), 'artwork', song ->> 'artwork',
      'preview', song ->> 'preview', 'start', coalesce((song ->> 'start')::int, 0),
      'clip', least(greatest(coalesce((song ->> 'clip')::int, 15000), 5000), 30000)) end,
    updated_at = now()
  where p.id = uid;
end $$;

create function public.set_profile_song(song jsonb) returns void
language sql security invoker set search_path = '' as $$ select private.set_profile_song(song) $$;

create function private.set_name_style(style text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  style := nullif(lower(btrim(coalesce(style, ''))), '');
  if style is not null and style not in ('aurora', 'sunset', 'ocean', 'gold', 'candy') then raise exception 'invalid_input'; end if;
  if style is not null and not private.is_verified_active(uid) then raise exception 'verified_required'; end if;
  update public.profiles p set name_style = style, updated_at = now() where p.id = uid;
end $$;

create function public.set_name_style(style text) returns void
language sql security invoker set search_path = '' as $$ select private.set_name_style(style) $$;

-- v3 plus the song, and the name style while the person is Verified.
create function private.get_profile_v4(target uuid)
 returns table(id uuid, username text, display_name text, bio text, avatar_path text, cover_path text,
               verified_at timestamptz, social_links jsonb, profile_song jsonb, name_style text)
 language plpgsql stable security definer set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
begin
  return query
    select p.id, p.username, p.display_name, p.bio, p.avatar_path, p.cover_path,
           case when p.verified_at is not null and (p.verified_until is null or p.verified_until > now()) then p.verified_at else null end,
           p.social_links, p.profile_song,
           case when private.is_verified_active(p.id) then p.name_style else null end
    from public.profiles p
    where p.id = target and p.username is not null
      and (p.id = uid or not private.is_blocked_between(uid, p.id));
end $function$;

create function public.get_profile_v4(user_id uuid)
 returns table(id uuid, username text, display_name text, bio text, avatar_path text, cover_path text,
               verified_at timestamptz, social_links jsonb, profile_song jsonb, name_style text)
 language sql stable security invoker set search_path = ''
as $$ select * from private.get_profile_v4(user_id) $$;

revoke all on function private.set_profile_song(jsonb) from public, anon, authenticated;
revoke all on function private.set_name_style(text) from public, anon, authenticated;
revoke all on function private.get_profile_v4(uuid) from public, anon;
revoke all on function public.set_profile_song(jsonb) from public, anon;
revoke all on function public.set_name_style(text) from public, anon;
revoke all on function public.get_profile_v4(uuid) from public, anon;
grant execute on function private.set_profile_song(jsonb) to authenticated;
grant execute on function private.set_name_style(text) to authenticated;
grant execute on function private.get_profile_v4(uuid) to authenticated;
grant execute on function public.set_profile_song(jsonb) to authenticated;
grant execute on function public.set_name_style(text) to authenticated;
grant execute on function public.get_profile_v4(uuid) to authenticated;

-- ---------- Story highlights ----------

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('highlights', 'highlights', false, 52428800, array['image/webp', 'image/jpeg', 'image/png', 'video/mp4'])
on conflict (id) do nothing;

create table private.highlights (
  id uuid primary key,
  owner_id uuid not null references public.profiles(id) on delete cascade,
  title text not null check (char_length(title) between 1 and 24),
  position int not null default 0,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index highlights_owner on private.highlights (owner_id, position);
alter table private.highlights enable row level security;

create table private.highlight_items (
  id uuid primary key,
  highlight_id uuid not null references private.highlights(id) on delete cascade,
  kind text not null check (kind in ('photo', 'video', 'text')),
  path text,
  caption text not null default '' check (char_length(caption) <= 700),
  duration_ms int,
  created_at timestamptz not null default now(),
  check ((kind = 'text') = (path is null))
);
create index highlight_items_highlight on private.highlight_items (highlight_id, created_at);
alter table private.highlight_items enable row level security;

-- Highlights are for the owner and their friends, never across a block.
create function private.can_see_highlights(owner uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select owner = (select auth.uid())
    or (private.are_friends((select auth.uid()), owner) and not private.is_blocked_between((select auth.uid()), owner))
$$;

create function private.can_read_highlight(object_name text) returns boolean
language sql stable security definer set search_path = '' as $$
  select private.can_see_highlights(nullif(split_part(object_name, '/', 1), '')::uuid)
$$;

revoke all on function private.can_see_highlights(uuid) from public, anon;
revoke all on function private.can_read_highlight(text) from public, anon;
grant execute on function private.can_see_highlights(uuid) to authenticated;
grant execute on function private.can_read_highlight(text) to authenticated;

create policy "read highlights" on storage.objects for select to authenticated
  using (bucket_id = 'highlights' and private.can_read_highlight(name));
create policy "add own highlights" on storage.objects for insert to authenticated
  with check (bucket_id = 'highlights' and (storage.foldername(name))[1] = (select auth.uid())::text);
create policy "remove own highlights" on storage.objects for delete to authenticated
  using (bucket_id = 'highlights' and (storage.foldername(name))[1] = (select auth.uid())::text);

-- [{"id","title","items":[{"id","kind","path","caption","durationMs","createdAt"}]}], or [] when not allowed.
create function private.get_highlights(target uuid) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_user();
  if not private.can_see_highlights(target) then return '[]'::jsonb; end if;
  return coalesce((
    select jsonb_agg(jsonb_build_object(
        'id', h.id, 'title', h.title,
        'items', coalesce((select jsonb_agg(jsonb_build_object(
            'id', i.id, 'kind', i.kind, 'path', i.path, 'caption', i.caption, 'durationMs', i.duration_ms, 'createdAt', i.created_at)
            order by i.created_at) from private.highlight_items i where i.highlight_id = h.id), '[]'::jsonb))
      order by h.position, h.created_at)
    from private.highlights h where h.owner_id = target
      and (target = (select auth.uid()) or exists (select 1 from private.highlight_items i where i.highlight_id = h.id))
  ), '[]'::jsonb);
end $$;

-- Creates [highlight_id] (made on the phone) or renames it. At most 30 per person.
create function private.save_highlight(highlight_id uuid, title text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  title := btrim(coalesce(title, ''));
  if highlight_id is null or char_length(title) not between 1 and 24 then raise exception 'invalid_input'; end if;
  update private.highlights h set title = save_highlight.title, updated_at = now() where h.id = highlight_id and h.owner_id = uid;
  if found then return; end if;
  if exists (select 1 from private.highlights h where h.id = highlight_id) then raise exception 'not_allowed'; end if;
  if (select count(*) from private.highlights h where h.owner_id = uid) >= 30 then raise exception 'limit_reached'; end if;
  insert into private.highlights (id, owner_id, title, position)
    values (highlight_id, uid, title, coalesce((select max(h.position) + 1 from private.highlights h where h.owner_id = uid), 0));
end $$;

-- The file must already be uploaded to highlights/<me>/<highlight>/<item>.<ext>. At most 100 items each.
create function private.add_highlight_item(highlight_id uuid, item_id uuid, kind text, path text, caption text, duration_ms int)
returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if not exists (select 1 from private.highlights h where h.id = highlight_id and h.owner_id = uid) then raise exception 'not_found'; end if;
  if kind not in ('photo', 'video', 'text') then raise exception 'invalid_input'; end if;
  if kind = 'text' then
    path := null;
    if char_length(btrim(coalesce(caption, ''))) = 0 then raise exception 'invalid_input'; end if;
  else
    if path is null or path !~ ('^' || uid::text || '/' || highlight_id::text || '/' || item_id::text || '\.(webp|jpg|png|mp4)$')
        or not exists (select 1 from storage.objects o where o.bucket_id = 'highlights' and o.name = path) then
      raise exception 'invalid_file';
    end if;
  end if;
  if (select count(*) from private.highlight_items i where i.highlight_id = add_highlight_item.highlight_id) >= 100 then
    raise exception 'limit_reached';
  end if;
  insert into private.highlight_items (id, highlight_id, kind, path, caption, duration_ms)
    values (item_id, highlight_id, kind, path, left(coalesce(caption, ''), 700), duration_ms);
  update private.highlights h set updated_at = now() where h.id = highlight_id;
end $$;

-- Return the file paths the phone should delete from the bucket.
create function private.remove_highlight_item(item_id uuid) returns text[]
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  gone text;
begin
  delete from private.highlight_items i using private.highlights h
    where i.id = item_id and h.id = i.highlight_id and h.owner_id = uid
    returning i.path into gone;
  return array_remove(array[gone], null);
end $$;

create function private.delete_highlight(highlight_id uuid) returns text[]
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  gone text[];
begin
  select coalesce(array_agg(i.path) filter (where i.path is not null), '{}') into gone
    from private.highlight_items i join private.highlights h on h.id = i.highlight_id
    where h.id = highlight_id and h.owner_id = uid;
  delete from private.highlights h where h.id = highlight_id and h.owner_id = uid;
  if not found then raise exception 'not_found'; end if;
  return gone;
end $$;

create function public.get_highlights(user_id uuid) returns jsonb
language sql stable security invoker set search_path = '' as $$ select private.get_highlights(user_id) $$;
create function public.save_highlight(highlight_id uuid, title text) returns void
language sql security invoker set search_path = '' as $$ select private.save_highlight(highlight_id, title) $$;
create function public.add_highlight_item(highlight_id uuid, item_id uuid, kind text, path text, caption text, duration_ms int) returns void
language sql security invoker set search_path = '' as $$ select private.add_highlight_item(highlight_id, item_id, kind, path, caption, duration_ms) $$;
create function public.remove_highlight_item(item_id uuid) returns text[]
language sql security invoker set search_path = '' as $$ select private.remove_highlight_item(item_id) $$;
create function public.delete_highlight(highlight_id uuid) returns text[]
language sql security invoker set search_path = '' as $$ select private.delete_highlight(highlight_id) $$;

revoke all on function private.get_highlights(uuid) from public, anon;
revoke all on function private.save_highlight(uuid, text) from public, anon;
revoke all on function private.add_highlight_item(uuid, uuid, text, text, text, int) from public, anon;
revoke all on function private.remove_highlight_item(uuid) from public, anon;
revoke all on function private.delete_highlight(uuid) from public, anon;
revoke all on function public.get_highlights(uuid) from public, anon;
revoke all on function public.save_highlight(uuid, text) from public, anon;
revoke all on function public.add_highlight_item(uuid, uuid, text, text, text, int) from public, anon;
revoke all on function public.remove_highlight_item(uuid) from public, anon;
revoke all on function public.delete_highlight(uuid) from public, anon;
grant execute on function private.get_highlights(uuid) to authenticated;
grant execute on function private.save_highlight(uuid, text) to authenticated;
grant execute on function private.add_highlight_item(uuid, uuid, text, text, text, int) to authenticated;
grant execute on function private.remove_highlight_item(uuid) to authenticated;
grant execute on function private.delete_highlight(uuid) to authenticated;
grant execute on function public.get_highlights(uuid) to authenticated;
grant execute on function public.save_highlight(uuid, text) to authenticated;
grant execute on function public.add_highlight_item(uuid, uuid, text, text, text, int) to authenticated;
grant execute on function public.remove_highlight_item(uuid) to authenticated;
grant execute on function public.delete_highlight(uuid) to authenticated;
