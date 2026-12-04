-- Relay v0.24 full-stack audit integrity fixes (applied to live project mewtlobdjevshyhpsobp)
-- Covers:
-- 1) Close Friends story E2E check_envelopes & group RPC guards
-- 2) Immediate access revocation for removed/unfriended/blocked Close Friends
-- 3) RLS defense-in-depth on private.close_friends, private.status_notes, private.referrals
-- 4) Story reaction push privacy (show_preview), mute check, and empty-DM fallback
-- 5) Note music artwork URL validation & v2 song column cleanup
-- 6) Covering foreign-key indexes & storage policies (avatar upsert + relay-files WITH CHECK)
-- 7) Optional destructive DDL section at bottom (run via SQL Editor / supabase db push):
--    drop/recreate conversations_close_story_of_fkey with ON DELETE CASCADE and delete rows in stories_follow_friends.

create or replace function private.check_envelopes(conversation uuid, uid uuid, device integer, envelopes jsonb)
returns void
language plpgsql
stable
security definer
set search_path to ''
as $function$
declare
  story boolean := (select c.type = 'story' or c.close_story_of is not null from private.conversations c where c.id = conversation);
  wanted text[];
  given text[];
begin
  perform private.require_device(uid, device);
  if envelopes is null or jsonb_typeof(envelopes) <> 'array'
      or jsonb_array_length(envelopes) not between (case when story then 0 else 1 end) and 400 then
    raise exception 'invalid_message';
  end if;
  if not story and not exists (select 1 from private.e2e_devices d join private.conversation_members m on m.user_id = d.user_id
      where m.conversation_id = conversation and d.user_id <> uid and m.left_seq is null) then
    raise exception 'no_keys';
  end if;
  select coalesce(array_agg(k order by k), '{}') into wanted from (
    select d.user_id::text || ':' || d.device_id::text k
    from private.e2e_devices d join private.conversation_members m on m.user_id = d.user_id
    where m.conversation_id = conversation and m.left_seq is null and not m.declined
      and not (d.user_id = uid and d.device_id = device)
      and (not story or private.sees_stories(d.level))) s;
  select coalesce(array_agg(k order by k), '{}') into given from (
    select (e ->> 'user') || ':' || (e ->> 'device') k from jsonb_array_elements(envelopes) e) s;
  if wanted <> given then raise exception 'devices_changed'; end if;
  if exists (select 1 from jsonb_array_elements(envelopes) e
      where (e ->> 'kind') not in ('2', '3') or char_length(coalesce(e ->> 'body', '')) not between 1 and 100000) then
    raise exception 'invalid_message';
  end if;
end $function$;

create or replace function private.require_admin(conversation uuid, uid uuid)
returns void
language plpgsql
stable
security definer
set search_path to ''
as $function$
begin
  if not exists (
    select 1 from private.conversations c
    where c.id = conversation and c.type = 'group' and c.close_story_of is null
  ) then raise exception 'not_found'; end if;
  if not private.is_active_member(conversation, uid) then raise exception 'not_member'; end if;
  if not (select m.admin from private.conversation_members m where m.conversation_id = conversation and m.user_id = uid) then
    raise exception 'not_admin';
  end if;
end $function$;

create or replace function private.leave_group(conversation uuid)
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  change bigint;
begin
  if not exists (
    select 1 from private.conversations c
    where c.id = conversation and c.type = 'group' and c.close_story_of is null
  ) then raise exception 'not_found'; end if;
  if not private.is_active_member(conversation, uid) then return; end if;
  change := private.group_notice(conversation, uid, jsonb_build_object('k', 'left'));
  update private.conversation_members m set left_seq = change, admin = false
    where m.conversation_id = conversation and m.user_id = uid;
  if not exists (select 1 from private.conversation_members m where m.conversation_id = conversation and m.left_seq is null and m.admin) then
    update private.conversation_members m set admin = true
      where (m.conversation_id, m.user_id) = (select x.conversation_id, x.user_id from private.conversation_members x
        where x.conversation_id = conversation and x.left_seq is null order by x.joined_at, x.user_id limit 1);
  end if;
  perform private.hint(conversation, 'message', change);
end $function$;

create or replace function private.can_read_media(object_name text)
returns boolean
language sql
stable
security definer
set search_path to ''
as $function$
  select exists (
      select 1 from private.conversation_members cm
      where cm.conversation_id = private.media_conversation(object_name)
        and cm.user_id = (select auth.uid())
        and not cm.declined
    )
    and (
      (split_part(object_name, '/', 2) = (select auth.uid())::text and not exists (
        select 1 from private.messages s where s.id = split_part(object_name, '/', 3)::uuid and s.media ->> 'once' = 'true'))
      or exists (
        select 1 from private.messages m
        where m.id = split_part(object_name, '/', 3)::uuid
          and m.deleted_at is null
          and not coalesce(m.media ->> 'once' = 'true' and m.sender_id = (select auth.uid()), false)
          and (m.media ->> 'path' = object_name or m.media ->> 'thumb_path' = object_name or m.preview ->> 'image_path' = object_name)))
$function$;

create or replace function private.page_messages(conversation uuid, before_seq bigint, max_rows integer)
returns setof public.message_card
language plpgsql
stable
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  gone bigint;
begin
  if not exists (
    select 1 from private.conversation_members cm
    where cm.conversation_id = conversation and cm.user_id = uid and not cm.declined
  ) then raise exception 'not_found'; end if;
  gone := private.left_seq(conversation, uid);
  return query
    select (private.card(m, uid)).* from private.messages m
    where m.conversation_id = conversation and (before_seq is null or m.seq < before_seq) and m.seq <= coalesce(gone, m.seq)
    order by m.seq desc limit least(greatest(coalesce(max_rows, 50), 1), 100);
end $function$;

create or replace function private.sync_messages(conversation uuid, after_change bigint, max_rows integer)
returns setof public.message_card
language plpgsql
stable
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  gone bigint;
begin
  if not exists (
    select 1 from private.conversation_members cm
    where cm.conversation_id = conversation and cm.user_id = uid and not cm.declined
  ) then raise exception 'not_found'; end if;
  gone := private.left_seq(conversation, uid);
  return query
    select (private.card(m, uid)).* from private.messages m
    where m.conversation_id = conversation and m.change_seq > coalesce(after_change, 0) and m.seq <= coalesce(gone, m.seq)
    order by m.change_seq, m.seq limit least(greatest(coalesce(max_rows, 200), 1), 200);
end $function$;

create or replace function private.my_close_story()
returns uuid
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  story uuid;
begin
  select c.id into story from private.conversations c where c.close_story_of = uid;
  if story is null then
    insert into private.conversations (type, close_story_of, title, disappear_seconds)
    values ('group', uid, 'close_friends', 86400)
    on conflict (close_story_of) where close_story_of is not null do nothing
    returning id into story;
    if story is null then
      select c.id into story from private.conversations c where c.close_story_of = uid;
    end if;
    insert into private.conversation_members (conversation_id, user_id, accepted, admin, declined, left_seq)
    values (story, uid, true, true, false, null)
    on conflict (conversation_id, user_id) do update set accepted = true, admin = true, declined = false, left_seq = null;
  end if;

  update private.conversation_members m
  set declined = true, left_seq = 0
  where m.conversation_id = story
    and m.user_id <> uid
    and not exists (
      select 1 from private.close_friends cf
      where cf.user_id = uid and cf.friend_id = m.user_id
        and exists (
          select 1 from private.friends f
          where (f.a = uid and f.b = cf.friend_id) or (f.b = uid and f.a = cf.friend_id)
        )
    );

  insert into private.conversation_members (conversation_id, user_id, accepted, declined, left_seq)
    select story, cf.friend_id, true, false, null
    from private.close_friends cf
    where cf.user_id = uid
      and exists (
        select 1 from private.friends f
        where (f.a = uid and f.b = cf.friend_id) or (f.b = uid and f.a = cf.friend_id)
      )
      and cf.friend_id <> private.relay_id()
    on conflict (conversation_id, user_id) do update
      set accepted = true, declined = false, left_seq = null;

  return story;
end $function$;

create or replace function private.set_close_friend_v2(target uuid, is_close boolean)
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  cf_story uuid;
begin
  perform private.set_close_friend(target, is_close);
  select c.id into cf_story from private.conversations c where c.close_story_of = uid;
  if cf_story is not null then
    if is_close and target <> private.relay_id() then
      insert into private.conversation_members (conversation_id, user_id, accepted, declined, left_seq)
      values (cf_story, target, true, false, null)
      on conflict (conversation_id, user_id) do update
        set accepted = true, declined = false, left_seq = null;
    else
      update private.conversation_members
      set declined = true, left_seq = 0
      where conversation_id = cf_story and user_id = target;
    end if;
  end if;
end $function$;

create or replace function private.inbox_of(uid uuid, story boolean)
returns setof public.inbox_card
language sql
stable
security definer
set search_path to ''
as $function$
    select c.id,
      case when c.close_story_of is not null then 'story' else c.type end,
      c.change_counter,
      p.id, p.username, p.display_name, p.avatar_path,
      case when c.type <> 'direct' then coalesce(g.delivered, 0) else coalesce(case when o.accepted then o.last_delivered_seq end, 0) end,
      case when c.type <> 'direct' then coalesce(g.seen, 0) else coalesce(case when o.accepted then o.shared_read_seq end, 0) end,
      l.card,
      (select count(*)::int from (
        select 1 from private.messages u
        where u.conversation_id = c.id and u.seq > me.last_read_seq and u.deleted_at is null
          and u.seq <= coalesce(me.left_seq, u.seq)
          and u.sender_id is distinct from uid
          and not exists (select 1 from private.hidden_messages h where h.user_id = uid and h.message_id = u.id)
        limit 100) x),
      me.pinned, me.archived, me.muted_until, me.accepted, coalesce(o.accepted, true), me.nickname, c.pinned_message_id, c.disappear_seconds,
      case when c.close_story_of is not null then 'close_friends' else c.title end,
      case when c.type = 'group' or c.story_of = uid or c.close_story_of = uid then (select array_agg(a.user_id order by a.joined_at, a.user_id)
        from private.conversation_members a where a.conversation_id = c.id and a.left_seq is null and not a.declined) end,
      me.admin, me.left_seq is not null
    from private.conversation_members me
    join private.conversations c on c.id = me.conversation_id
    left join private.conversation_members o on o.conversation_id = c.id and o.user_id <> uid and c.type = 'direct'
    left join public.profiles p on p.id = coalesce(o.user_id, c.story_of, c.close_story_of)
    left join lateral (
      select min(x.last_delivered_seq) delivered, min(x.shared_read_seq) seen from private.conversation_members x
      where c.type = 'group' and c.close_story_of is null and x.conversation_id = c.id and x.user_id <> uid and x.left_seq is null) g on true
    left join lateral (
      select to_jsonb(private.card(m, uid)) as card from private.messages m
      where m.conversation_id = c.id and m.seq <= coalesce(me.left_seq, m.seq)
        and not exists (select 1 from private.hidden_messages h where h.user_id = uid and h.message_id = m.id)
      order by m.seq desc limit 1) l on true
    where me.user_id = uid and not me.declined
      and (c.type = 'story' or c.close_story_of is not null) = story
      and (
        c.close_story_of is null
        or c.close_story_of = uid
        or (
          not private.is_blocked_between(uid, c.close_story_of)
          and private.are_friends(uid, c.close_story_of)
          and exists (select 1 from private.close_friends cf where cf.user_id = c.close_story_of and cf.friend_id = uid)
        )
      )
      and (story or c.last_message_at is not null or me.accepted)
      and (story or not me.removed or l.card is not null)
$function$;

alter table private.close_friends enable row level security;
alter table private.status_notes enable row level security;
alter table private.referrals enable row level security;

create or replace function private.queue_story_reaction_push()
returns trigger
language plpgsql
security definer
set search_path to ''
as $function$
declare
  msg private.messages;
  chat private.conversations;
  owner_id uuid;
  reactor public.profiles;
  dm_id uuid;
  nick text;
  dm_muted timestamptz;
  settings public.user_settings;
begin
  select m.* into msg from private.messages m where m.id = new.message_id;
  if msg.id is null or msg.deleted_at is not null then return null; end if;
  select c.* into chat from private.conversations c where c.id = msg.conversation_id;
  owner_id := coalesce(chat.story_of, chat.close_story_of);
  if owner_id is null or owner_id = new.user_id then return null; end if;
  if private.is_blocked_between(new.user_id, owner_id) then return null; end if;
  select s.* into settings from public.user_settings s where s.user_id = owner_id;
  if settings.user_id is null or not settings.notify_messages then return null; end if;
  if not exists (select 1 from private.devices d where d.user_id = owner_id) then return null; end if;

  select p.* into reactor from public.profiles p where p.id = new.user_id;
  select c.id into dm_id
  from private.conversations c
  join private.conversation_members m1 on m1.conversation_id = c.id and m1.user_id = owner_id
  join private.conversation_members m2 on m2.conversation_id = c.id and m2.user_id = new.user_id
  where c.type = 'direct'
  limit 1;

  if dm_id is not null then
    select m.nickname, m.muted_until into nick, dm_muted
    from private.conversation_members m
    where m.conversation_id = dm_id and m.user_id = owner_id;
    if dm_muted is not null and dm_muted > now() then return null; end if;
  end if;

  insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
  values (
    'message',
    owner_id,
    jsonb_build_object(
      'conversationId', coalesce(dm_id::text, ''),
      'messageId', 'story_react:' || new.message_id || ':' || new.user_id || ':' || new.emoji,
      'senderId', new.user_id,
      'senderName', coalesce(nick, nullif(reactor.display_name, ''), reactor.username, 'Someone'),
      'type', case when settings.show_preview then 'story_react' else '' end,
      'request', 'false',
      'senderAvatar', coalesce(reactor.avatar_path, ''),
      'preview', case when settings.show_preview then 'Reacted ' || new.emoji || ' to your story' else '' end,
      'sentAt', (extract(epoch from now()) * 1000)::bigint::text
    ),
    'story_react:' || new.message_id || ':' || new.user_id || ':' || new.emoji
  )
  on conflict (dedupe_key) do nothing;
  return null;
end $function$;

create or replace function private.set_status_note_v2(note text, note_audience text default 'friends')
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  clean text := btrim(coalesce(note, ''));
  aud text := case when note_audience = 'close_friends' then 'close_friends' else 'friends' end;
begin
  if clean = '' then
    perform private.set_status_note('');
    return;
  end if;
  if char_length(clean) > 60 then
    raise exception 'invalid_text';
  end if;
  perform private.check_rate(uid, 'status_note', 20, interval '1 hour');
  insert into private.status_notes (
    user_id, text, audience, song_title, song_artist, song_artwork, song_preview_url, song_start_ms, expires_at, updated_at
  )
  values (uid, clean, aud, null, null, null, null, 0, now() + interval '24 hours', now())
  on conflict (user_id) do update
    set text = excluded.text,
        audience = excluded.audience,
        song_title = null,
        song_artist = null,
        song_artwork = null,
        song_preview_url = null,
        song_start_ms = 0,
        expires_at = excluded.expires_at,
        updated_at = excluded.updated_at;
end $function$;

create or replace function private.set_status_note_v3(
  note text default '',
  note_audience text default 'friends',
  s_title text default null,
  s_artist text default null,
  s_artwork text default null,
  s_preview_url text default null,
  s_start_ms int default 0
)
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  clean text := btrim(coalesce(note, ''));
  aud text := case when note_audience = 'close_friends' then 'close_friends' else 'friends' end;
  clean_title text := nullif(btrim(coalesce(s_title, '')), '');
  clean_artist text := nullif(btrim(coalesce(s_artist, '')), '');
  clean_art text := nullif(btrim(coalesce(s_artwork, '')), '');
  clean_url text := nullif(btrim(coalesce(s_preview_url, '')), '');
  safe_start int := greatest(0, least(coalesce(s_start_ms, 0), 30000));
  stored_text text;
begin
  if clean = '' and clean_title is null then
    perform private.set_status_note('');
    return;
  end if;
  if char_length(clean) > 60 then
    raise exception 'invalid_text';
  end if;
  if clean_title is not null and (
    char_length(clean_title) > 120
    or clean_url is null
    or left(clean_url, 8) <> 'https://'
    or (clean_art is not null and left(clean_art, 8) <> 'https://')
  ) then
    raise exception 'invalid_text';
  end if;
  stored_text := case when clean <> '' then clean else left('🎵 ' || clean_title, 60) end;
  perform private.check_rate(uid, 'status_note', 20, interval '1 hour');
  insert into private.status_notes (
    user_id, text, audience, song_title, song_artist, song_artwork, song_preview_url, song_start_ms, expires_at, updated_at
  )
  values (
    uid, stored_text, aud, clean_title, left(coalesce(clean_artist, ''), 120), left(coalesce(clean_art, ''), 500), left(clean_url, 500), safe_start, now() + interval '24 hours', now()
  )
  on conflict (user_id) do update
    set text = excluded.text,
        audience = excluded.audience,
        song_title = excluded.song_title,
        song_artist = excluded.song_artist,
        song_artwork = excluded.song_artwork,
        song_preview_url = excluded.song_preview_url,
        song_start_ms = excluded.song_start_ms,
        expires_at = excluded.expires_at,
        updated_at = excluded.updated_at;
end $function$;

create index if not exists close_friends_friend_id_idx on private.close_friends (friend_id);
create index if not exists e2e_resend_user_device_idx on private.e2e_resend (user_id, device_id);
create index if not exists media_receipts_user_id_idx on private.media_receipts (user_id);
create index if not exists scheduled_messages_conversation_id_idx on private.scheduled_messages (conversation_id);
create index if not exists uploads_user_id_idx on private.uploads (user_id);
create index if not exists relay_deliveries_user_id_idx on private.relay_deliveries (user_id);
create index if not exists relay_receipts_user_id_idx on private.relay_receipts (user_id);
create index if not exists relay_faq_category_id_idx on private.relay_faq (category_id);
create index if not exists relay_threads_assigned_to_idx on private.relay_threads (assigned_to);

do $$
begin
  if not exists (select 1 from pg_policies where schemaname = 'storage' and tablename = 'objects' and policyname = 'update own avatar') then
    create policy "update own avatar" on storage.objects for update to authenticated
      using (bucket_id = 'avatars' and (storage.foldername(name))[1] = ((select auth.uid()))::text)
      with check (bucket_id = 'avatars' and (storage.foldername(name))[1] = ((select auth.uid()))::text);
  end if;
end $$;

alter policy "admins change relay files" on storage.objects
  using (bucket_id = 'relay-files' and private.is_relay_admin_now())
  with check (bucket_id = 'relay-files' and private.is_relay_admin_now());
