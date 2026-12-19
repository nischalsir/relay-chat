-- Deleting a channel: its owner asks, a Relay admin decides. While a request waits the channel is on hold: followers
-- see it as deleted and can read it, but nobody posts, edits, reacts or follows, and search leaves it out.

create table private.channel_deletions (
  id uuid primary key default gen_random_uuid(),
  channel_id uuid references private.conversations (id) on delete set null,
  title text not null,
  requested_by uuid references auth.users (id) on delete set null,
  reason text check (reason is null or char_length(reason) <= 300),
  status text not null default 'pending' check (status in ('pending', 'approved', 'declined', 'cancelled')),
  answer text check (answer is null or char_length(answer) <= 300),
  created_at timestamptz not null default clock_timestamp(),
  decided_at timestamptz,
  decided_by uuid references auth.users (id) on delete set null
);
alter table private.channel_deletions enable row level security;
revoke all on private.channel_deletions from public, anon, authenticated;
create unique index channel_deletions_one_open on private.channel_deletions (channel_id) where status = 'pending';
create index channel_deletions_waiting on private.channel_deletions (created_at) where status = 'pending';

create function private.channel_held(channel uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (select 1 from private.channel_deletions d where d.channel_id = channel and d.status = 'pending')
$$;

-- Asking and changing my mind -------------------------------------------------------------------------------------------
-- The person who started the channel, while they still run it.
create function private.is_channel_owner(channel uuid, uid uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select private.is_channel_admin(channel, uid)
    and exists (select 1 from private.conversations c where c.id = channel and c.created_by = uid)
$$;

create function private.request_channel_deletion(channel uuid, words text) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  c private.conversations;
  request uuid;
begin
  select x.* into c from private.conversations x where x.id = channel and x.type = 'channel' for update;
  if not found then raise exception 'not_found'; end if;
  if not private.is_channel_owner(channel, uid) then raise exception 'not_owner'; end if;
  words := nullif(btrim(coalesce(words, '')), '');
  if char_length(coalesce(words, '')) > 300 then raise exception 'invalid_input'; end if;
  if private.channel_held(channel) then raise exception 'already_asked'; end if;
  perform private.check_rate(uid, 'delete_channel', 5, interval '1 day');
  insert into private.channel_deletions (channel_id, title, requested_by, reason) values (channel, c.title, uid, words)
    returning id into request;
  perform private.channel_changed(channel);
  perform private.relay_say(uid,
    'We got your request to delete the channel "' || c.title || '". It shows as deleted to its followers while a person on '
      || 'the Relay team looks at it. To keep the channel, open its Edit page.',
    jsonb_build_object('k', 'system', 'channel_deletion', request));
  return request;
end $$;

-- Off hold: a countdown that ran out meanwhile is over, and doesn't post late.
create function private.release_channel(channel uuid) returns void
language plpgsql security definer set search_path = '' as $$
begin
  update private.conversations c set countdown_posted_at = now()
    where c.id = channel and c.countdown_at <= now() and c.countdown_posted_at is null;
  perform private.channel_changed(channel);
end $$;

create function private.cancel_channel_deletion(channel uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if not private.is_channel(channel) then raise exception 'not_found'; end if;
  if not private.is_channel_owner(channel, uid) then raise exception 'not_owner'; end if;
  update private.channel_deletions d set status = 'cancelled', decided_at = now()
    where d.channel_id = channel and d.status = 'pending';
  if not found then raise exception 'not_found'; end if;
  perform private.release_channel(channel);
end $$;

-- Reviewing ---------------------------------------------------------------------------------------------------------------
create function private.relay_admin_channel_deletions()
returns table (id uuid, channel_id uuid, title text, user_id uuid, username text, display_name text, avatar_path text,
  followers int, posts int, reason text, created_at timestamptz)
language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_relay_admin_for('channels');
  return query select d.id, d.channel_id, d.title, d.requested_by, p.username, p.display_name, p.avatar_path,
      (select count(*)::int from private.conversation_members m where m.conversation_id = d.channel_id and m.left_seq is null),
      (select count(*)::int from private.messages m where m.conversation_id = d.channel_id and m.deleted_at is null),
      d.reason, d.created_at
    from private.channel_deletions d left join public.profiles p on p.id = d.requested_by
    where d.status = 'pending' order by d.created_at limit 200;
end $$;

create function private.relay_admin_decide_channel_deletion(request uuid, approve boolean, words text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin_for('channels');
  d private.channel_deletions;
  followers uuid[];
  member uuid;
begin
  select x.* into d from private.channel_deletions x where x.id = request for update;
  if not found then raise exception 'not_found'; end if;
  if d.status <> 'pending' then raise exception 'already_decided'; end if;
  if d.requested_by = admin then raise exception 'own_application'; end if;
  words := left(nullif(btrim(coalesce(words, '')), ''), 300);
  update private.channel_deletions x set status = case when coalesce(approve, false) then 'approved' else 'declined' end,
      answer = words, decided_at = now(), decided_by = admin where x.id = request;
  if coalesce(approve, false) then
    select array_agg(m.user_id) into followers from private.conversation_members m where m.conversation_id = d.channel_id;
    -- Posts and followers go with it; the cleanup job sweeps the files nothing uses any more.
    delete from private.conversations c where c.id = d.channel_id and c.type = 'channel';
    foreach member in array coalesce(followers, '{}') loop
      perform realtime.send(jsonb_build_object('conversation_id', d.channel_id, 'change_seq', 0), 'message', 'user:' || member, true);
    end loop;
  elsif d.channel_id is not null then
    perform private.release_channel(d.channel_id);
  end if;
  if d.requested_by is not null then
    perform private.relay_say(d.requested_by,
      case when coalesce(approve, false) then 'Your channel "' || d.title || '" is deleted.'
        else 'We didn''t delete your channel "' || d.title || '", so it is back to normal.' end || coalesce(' ' || words, ''),
      jsonb_build_object('k', 'system', 'channel_deletion', request));
  end if;
  insert into private.relay_audit (actor, action, target_user, details)
    values (admin, case when coalesce(approve, false) then 'channel_deleted' else 'channel_kept' end, d.requested_by,
      jsonb_build_object('request', request, 'channel', d.channel_id, 'title', d.title));
end $$;

-- The hold, in what is already there ----------------------------------------------------------------------------------------
create function pg_temp.v94_patch(fn regprocedure, old text, new text) returns void language plpgsql as $$
declare
  before text := pg_get_functiondef(fn);
begin
  if position(old in before) = 0 then raise exception '% did not change', fn; end if;
  execute replace(before, old, new);
end $$;

select pg_temp.v94_patch('private.channels_admin_only()', 'if new.type in (''encrypted'', ''call'')',
  'if private.channel_held(new.conversation_id) then raise exception ''channel_deleted''; end if;
  if new.type in (''encrypted'', ''call'')');
select pg_temp.v94_patch('private.check_can_reach(uuid, uuid)', 'if kind = ''channel'' then',
  'if kind = ''channel'' then
    if private.channel_held(conversation) then raise exception ''channel_deleted''; end if;');
select pg_temp.v94_patch('private.check_can_react(uuid, uuid)', 'if private.is_channel(conversation) then',
  'if private.is_channel(conversation) then
    if private.channel_held(conversation) then raise exception ''channel_deleted''; end if;');
select pg_temp.v94_patch('private.require_channel_admin(uuid)', 'return uid;',
  'if private.channel_held(channel) then raise exception ''channel_deleted''; end if;
  return uid;');
select pg_temp.v94_patch('private.follow_channel(uuid)', 'if not private.is_channel(channel) then raise exception ''not_found''; end if;',
  'if not private.is_channel(channel) then raise exception ''not_found''; end if;
  if private.channel_held(channel) then raise exception ''channel_deleted''; end if;');
select pg_temp.v94_patch('private.search_channels(text)', 'c.title ilike pattern', 'c.title ilike pattern and not private.channel_held(c.id)');
select pg_temp.v94_patch('private.search_channels_v2(text)', 'c.title ilike pattern', 'c.title ilike pattern and not private.channel_held(c.id)');
select pg_temp.v94_patch('private.post_due_countdowns()', 'and x.countdown_posted_at is null',
  'and x.countdown_posted_at is null and not private.channel_held(x.id)');
select pg_temp.v94_patch('private.get_channel_page(uuid)', '''admin'', private.is_channel_admin(c.id, uid),',
  '''admin'', private.is_channel_admin(c.id, uid),
    ''owner'', private.is_channel_owner(c.id, uid),
    ''held'', private.channel_held(c.id),');
select pg_temp.v94_patch('private.inbox_of(uuid, boolean, boolean)', 'then ''close_friends'' else c.title end',
  'then ''close_friends'' when c.type = ''channel'' and private.channel_held(c.id) then c.title || '' · Deleted'' else c.title end');
select pg_temp.v94_patch('private.relay_admin_overview()', '(select count(*) from private.channel_requests r where r.status = ''pending'') end',
  '(select count(*) from private.channel_requests r where r.status = ''pending'')
      + (select count(*) from private.channel_deletions d where d.status = ''pending'') end');
drop function pg_temp.v94_patch(regprocedure, text, text);

-- For the storage-cleanup function: channel photos and covers a day old that no channel uses. --------------------------------
create function private.channel_files_to_remove(batch int) returns table (bucket text, path text)
language sql stable security definer set search_path = '' as $$
  select o.bucket_id, o.name from storage.objects o
    where o.bucket_id in ('avatars', 'covers') and o.name like 'channels/%' and o.created_at < now() - interval '1 day'
      and not exists (select 1 from private.conversations c
        where c.type = 'channel' and o.name = case when o.bucket_id = 'covers' then c.cover_path else c.photo_path end)
    limit batch
$$;

-- Public names --------------------------------------------------------------------------------------------------------------
create function public.request_channel_deletion(conversation_id uuid, reason text) returns uuid
language sql security invoker set search_path = '' as $$ select private.request_channel_deletion($1, $2) $$;
create function public.cancel_channel_deletion(conversation_id uuid) returns void
language sql security invoker set search_path = '' as $$ select private.cancel_channel_deletion($1) $$;
create function public.relay_admin_channel_deletions()
returns table (id uuid, channel_id uuid, title text, user_id uuid, username text, display_name text, avatar_path text,
  followers int, posts int, reason text, created_at timestamptz)
language sql stable security invoker set search_path = '' as $$ select * from private.relay_admin_channel_deletions() $$;
create function public.relay_admin_decide_channel_deletion(request_id uuid, approve boolean, reason text) returns void
language sql security invoker set search_path = '' as $$ select private.relay_admin_decide_channel_deletion($1, $2, $3) $$;
create function public.channel_files_to_remove(batch int) returns table (bucket text, path text)
language sql stable security invoker set search_path = '' as $$ select * from private.channel_files_to_remove($1) $$;

revoke execute on function
  private.channel_held(uuid), private.is_channel_owner(uuid, uuid), private.release_channel(uuid),
  private.request_channel_deletion(uuid, text), private.cancel_channel_deletion(uuid), private.relay_admin_channel_deletions(),
  private.relay_admin_decide_channel_deletion(uuid, boolean, text), private.channel_files_to_remove(int),
  public.request_channel_deletion(uuid, text), public.cancel_channel_deletion(uuid), public.relay_admin_channel_deletions(),
  public.relay_admin_decide_channel_deletion(uuid, boolean, text), public.channel_files_to_remove(int)
from public, anon, authenticated;
grant execute on function
  private.request_channel_deletion(uuid, text), private.cancel_channel_deletion(uuid), private.relay_admin_channel_deletions(),
  private.relay_admin_decide_channel_deletion(uuid, boolean, text),
  public.request_channel_deletion(uuid, text), public.cancel_channel_deletion(uuid), public.relay_admin_channel_deletions(),
  public.relay_admin_decide_channel_deletion(uuid, boolean, text)
to authenticated;
grant execute on function private.channel_files_to_remove(int), public.channel_files_to_remove(int) to service_role;
