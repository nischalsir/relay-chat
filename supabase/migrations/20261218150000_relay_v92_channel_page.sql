-- Channel page: a photo, a cover, a countdown and an announcement (the pinned post), shown above the posts.
-- Only the channel's active admins change them. No existing function changes shape: the page is new functions, and the
-- chat list carries the channel photo in the existing other_avatar_path (apps before this ignore it for channels).

alter table private.conversations
  add column photo_path text,
  add column cover_path text,
  add column countdown_title text check (countdown_title is null or char_length(countdown_title) between 1 and 60),
  add column countdown_at timestamptz,
  add column countdown_by uuid references auth.users (id) on delete set null,
  add column countdown_posted_at timestamptz;

create index conversations_countdowns_due on private.conversations (countdown_at)
  where countdown_at is not null and countdown_posted_at is null;

-- Who runs a channel ----------------------------------------------------------------------------------------------
create function private.is_channel_admin(channel uuid, uid uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (select 1 from private.conversations c
    join private.conversation_members m on m.conversation_id = c.id
    where c.id = channel and c.type = 'channel' and m.user_id = uid and m.admin and m.left_seq is null)
$$;

create function private.require_channel_admin(channel uuid) returns uuid
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if channel is null or not private.is_channel(channel) then raise exception 'not_found'; end if;
  if not private.is_channel_admin(channel, uid) then raise exception 'not_admin'; end if;
  return uid;
end $$;

-- channels/<channel id>/<uuid>.webp
create function private.channel_file_ok(channel uuid, path text) returns boolean
language sql immutable set search_path = '' as $$
  select coalesce(path ~ ('^channels/' || channel::text || '/[0-9a-f]{8}-([0-9a-f]{4}-){3}[0-9a-f]{12}\.webp$'), false)
$$;

-- Open apps read the chat again after a page change.
create function private.channel_changed(channel uuid) returns void
language plpgsql security definer set search_path = '' as $$
begin
  perform private.next_change(channel);
  perform private.hint(channel, 'receipt', 0);
end $$;

-- The page ---------------------------------------------------------------------------------------------------------
create function private.get_channel_page(channel uuid) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  c private.conversations;
begin
  select * into c from private.conversations x where x.id = channel and x.type = 'channel';
  if not found then return null; end if;
  return jsonb_build_object(
    'id', c.id,
    'title', c.title,
    'about', c.about,
    'photo', c.photo_path,
    'cover', c.cover_path,
    'followers', (select count(*)::int from private.conversation_members m where m.conversation_id = c.id and m.left_seq is null),
    'following', exists (select 1 from private.conversation_members m
      where m.conversation_id = c.id and m.user_id = uid and m.left_seq is null),
    'admin', private.is_channel_admin(c.id, uid),
    'countdown', case when c.countdown_at is not null and c.countdown_at > now() - interval '24 hours' then
      jsonb_build_object('title', c.countdown_title, 'at', c.countdown_at, 'by_me', c.countdown_by = uid) end,
    'announcement', (select jsonb_build_object('id', m.id, 'text', m.text, 'kind', m.type)
      from private.messages m where m.id = c.pinned_message_id and m.deleted_at is null));
end $$;

create function private.set_channel_title(channel uuid, words text) returns void
language plpgsql security definer set search_path = '' as $$
begin
  perform private.require_channel_admin(channel);
  words := btrim(coalesce(words, ''));
  if char_length(words) not between 1 and 50 then raise exception 'invalid_input'; end if;
  update private.conversations c set title = words where c.id = channel;
  perform private.channel_changed(channel);
end $$;

create function private.set_channel_photo(channel uuid, path text) returns void
language plpgsql security definer set search_path = '' as $$
begin
  perform private.require_channel_admin(channel);
  if path is not null and not private.channel_file_ok(channel, path) then raise exception 'invalid_input'; end if;
  update private.conversations c set photo_path = path where c.id = channel;
  perform private.channel_changed(channel);
end $$;

create function private.set_channel_cover(channel uuid, path text) returns void
language plpgsql security definer set search_path = '' as $$
begin
  perform private.require_channel_admin(channel);
  if path is not null and not private.channel_file_ok(channel, path) then raise exception 'invalid_input'; end if;
  update private.conversations c set cover_path = path where c.id = channel;
  perform private.channel_changed(channel);
end $$;

-- One countdown per channel; a null title removes it.
create function private.set_channel_countdown(channel uuid, words text, at timestamptz) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_channel_admin(channel);
begin
  if words is null then
    update private.conversations c set countdown_title = null, countdown_at = null, countdown_by = null,
      countdown_posted_at = null where c.id = channel;
  else
    words := btrim(words);
    if char_length(words) not between 1 and 60 or at is null or at <= now() or at > now() + interval '366 days' then
      raise exception 'invalid_input';
    end if;
    update private.conversations c set countdown_title = words, countdown_at = at, countdown_by = uid,
      countdown_posted_at = null where c.id = channel;
  end if;
  perform private.channel_changed(channel);
end $$;

-- Every minute: countdowns that have run out post "⏳ <title> is starting now" once, from the admin who set them.
create function private.post_due_countdowns() returns integer
language plpgsql security definer set search_path = '' as $$
declare
  c record;
  change bigint;
  at timestamptz;
  posted integer := 0;
begin
  for c in select x.id, x.countdown_title, x.countdown_by from private.conversations x
      where x.type = 'channel' and x.countdown_at <= now() and x.countdown_posted_at is null
      for update skip locked loop
    if c.countdown_by is not null and private.is_channel_admin(c.id, c.countdown_by) then
      change := private.next_change(c.id);
      insert into private.messages (id, conversation_id, seq, change_seq, sender_id, type, text)
        values (gen_random_uuid(), c.id, change, change, c.countdown_by, 'text', '⏳ ' || c.countdown_title || ' is starting now')
        returning sent_at into at;
      update private.conversations x set last_message_at = at where x.id = c.id;
      perform private.hint(c.id, 'message', change);
      posted := posted + 1;
    end if;
    update private.conversations x set countdown_posted_at = now() where x.id = c.id;
  end loop;
  return posted;
end $$;

-- Search, with the photo ----------------------------------------------------------------------------------------------
create function private.search_channels_v2(words text)
returns table (id uuid, title text, about text, followers int, following boolean, photo text)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  pattern text;
begin
  words := btrim(coalesce(words, ''));
  if char_length(words) < 2 then return; end if;
  pattern := '%' || replace(replace(replace(left(words, 50), '\', '\\'), '%', '\%'), '_', '\_') || '%';
  return query select c.id, c.title, c.about, f.n,
      exists (select 1 from private.conversation_members m where m.conversation_id = c.id and m.user_id = uid and m.left_seq is null),
      c.photo_path
    from private.conversations c
    cross join lateral (select count(*)::int as n from private.conversation_members m
      where m.conversation_id = c.id and m.left_seq is null) f
    where c.type = 'channel' and c.title ilike pattern
    order by f.n desc, c.title limit 30;
end $$;

-- The chat list shows the channel photo ------------------------------------------------------------------------------
do $$
declare
  fn regprocedure := 'private.inbox_of(uuid, boolean, boolean)'::regprocedure;
  before text := pg_get_functiondef(fn);
  after text := replace(before, 'p.id, p.username, p.display_name, p.avatar_path,',
    'p.id, p.username, p.display_name, case when c.type = ''channel'' then c.photo_path else p.avatar_path end,');
begin
  if after = before then raise exception 'inbox_of did not change'; end if;
  execute after;
end $$;

-- Storage: channel admins upload under channels/<id>/; anyone signed in reads what a channel page uses -----------------
create function private.channel_admin_path(object_name text) returns boolean
language plpgsql stable security definer set search_path = '' as $$
declare
  folder text := split_part(coalesce(object_name, ''), '/', 2);
begin
  if split_part(coalesce(object_name, ''), '/', 1) <> 'channels'
      or folder !~* '^[0-9a-f]{8}-([0-9a-f]{4}-){3}[0-9a-f]{12}$' then
    return false;
  end if;
  return private.is_channel_admin(folder::uuid, (select auth.uid()));
end $$;

create function private.channel_file_in_use(object_name text, is_cover boolean) returns boolean
language sql stable security definer set search_path = '' as $$
  select (select auth.uid()) is not null and exists (select 1 from private.conversations c
    where c.type = 'channel' and object_name = case when is_cover then c.cover_path else c.photo_path end)
$$;

create policy "channel admins add photo" on storage.objects for insert to authenticated
  with check (bucket_id = 'avatars' and private.channel_admin_path(name));
create policy "channel admins add cover" on storage.objects for insert to authenticated
  with check (bucket_id = 'covers' and private.channel_admin_path(name));
create policy "read channel photos" on storage.objects for select to authenticated
  using (bucket_id = 'avatars' and name like 'channels/%' and (private.channel_file_in_use(name, false) or private.channel_admin_path(name)));
create policy "read channel covers" on storage.objects for select to authenticated
  using (bucket_id = 'covers' and name like 'channels/%' and (private.channel_file_in_use(name, true) or private.channel_admin_path(name)));

select cron.schedule('channel-countdowns', '* * * * *', $$ select private.post_due_countdowns() $$);

-- Public names -----------------------------------------------------------------------------------------------------
create function public.get_channel_page(conversation_id uuid) returns jsonb
language sql stable security invoker set search_path = '' as $$ select private.get_channel_page($1) $$;
create function public.set_channel_title(conversation_id uuid, title text) returns void
language sql security invoker set search_path = '' as $$ select private.set_channel_title($1, $2) $$;
create function public.set_channel_photo(conversation_id uuid, path text) returns void
language sql security invoker set search_path = '' as $$ select private.set_channel_photo($1, $2) $$;
create function public.set_channel_cover(conversation_id uuid, path text) returns void
language sql security invoker set search_path = '' as $$ select private.set_channel_cover($1, $2) $$;
create function public.set_channel_countdown(conversation_id uuid, title text, at timestamptz) returns void
language sql security invoker set search_path = '' as $$ select private.set_channel_countdown($1, $2, $3) $$;
create function public.search_channels_v2(words text)
returns table (id uuid, title text, about text, followers int, following boolean, photo text)
language sql stable security invoker set search_path = '' as $$ select * from private.search_channels_v2($1) $$;

-- Grants -----------------------------------------------------------------------------------------------------------
revoke execute on function
  private.is_channel_admin(uuid, uuid), private.require_channel_admin(uuid), private.channel_file_ok(uuid, text),
  private.channel_changed(uuid), private.get_channel_page(uuid), private.set_channel_title(uuid, text),
  private.set_channel_photo(uuid, text), private.set_channel_cover(uuid, text),
  private.set_channel_countdown(uuid, text, timestamptz), private.post_due_countdowns(), private.search_channels_v2(text),
  private.channel_admin_path(text), private.channel_file_in_use(text, boolean),
  public.get_channel_page(uuid), public.set_channel_title(uuid, text), public.set_channel_photo(uuid, text),
  public.set_channel_cover(uuid, text), public.set_channel_countdown(uuid, text, timestamptz), public.search_channels_v2(text)
from public, anon, authenticated;
grant execute on function
  private.get_channel_page(uuid), private.set_channel_title(uuid, text), private.set_channel_photo(uuid, text),
  private.set_channel_cover(uuid, text), private.set_channel_countdown(uuid, text, timestamptz), private.search_channels_v2(text),
  private.channel_admin_path(text), private.channel_file_in_use(text, boolean),
  public.get_channel_page(uuid), public.set_channel_title(uuid, text), public.set_channel_photo(uuid, text),
  public.set_channel_cover(uuid, text), public.set_channel_countdown(uuid, text, timestamptz), public.search_channels_v2(text)
to authenticated;
