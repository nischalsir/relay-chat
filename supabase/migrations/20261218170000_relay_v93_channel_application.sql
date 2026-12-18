-- Stricter channel applications: type, what they'll post, why, an optional link and an ID card. Reviewers can approve,
-- reject or ask for more. ID photos live in a private bucket only channel reviewers can open, and only while an open
-- application points at them; deciding (or 30 days of waiting) forgets them and queues them for deletion.

alter table private.channel_requests drop constraint channel_requests_status_check;
alter table private.channel_requests add constraint channel_requests_status_check
  check (status in ('pending', 'needs_more', 'approved', 'rejected'));
alter table private.channel_requests
  add column kind text check (kind is null or kind in ('shop', 'school', 'club', 'creator', 'news', 'other')),
  add column why text check (why is null or char_length(why) <= 300),
  add column link text check (link is null or char_length(link) <= 200),
  add column id_name text check (id_name is null or char_length(id_name) <= 80),
  add column id_type text check (id_type is null or id_type in ('citizenship', 'passport', 'licence', 'national_id')),
  add column id_front text,
  add column id_back text,
  add column consent_at timestamptz,
  add column asked_more_at timestamptz,
  add column submitted_at timestamptz not null default now();
drop index private.channel_requests_one_open;
create unique index channel_requests_one_open on private.channel_requests (user_id) where status in ('pending', 'needs_more');

-- ID photos waiting for the storage-cleanup function.
create table private.id_photo_deletions (
  path text primary key,
  at timestamptz not null default now()
);
alter table private.id_photo_deletions enable row level security;

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types) values
  ('relay-ids', 'relay-ids', false, 5242880, array['image/jpeg', 'image/png', 'image/webp'])
  on conflict (id) do nothing;

-- Checks ------------------------------------------------------------------------------------------------------------
-- A photo of uid's own, uploaded to relay-ids/<uid>/<uuid>.webp, a picture under 5 MB, and no other application's.
create function private.id_photo_ok(uid uuid, path text, request uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select coalesce(path ~ ('^' || uid::text || '/[0-9a-f]{8}-([0-9a-f]{4}-){3}[0-9a-f]{12}\.webp$'), false)
    and exists (select 1 from storage.objects o
      where o.bucket_id = 'relay-ids' and o.name = path and o.owner_id = uid::text
        and coalesce(o.metadata ->> 'mimetype', '') in ('image/jpeg', 'image/png', 'image/webp')
        and coalesce((o.metadata ->> 'size')::bigint, 0) between 1 and 5242880)
    and not exists (select 1 from private.channel_requests r
      where (r.id_front = path or r.id_back = path) and r.id is distinct from request)
$$;

-- Trims and checks the written parts; raises invalid_name or invalid_input.
create function private.clean_application(
  inout name text, inout kind text, inout about text, inout why text, inout link text, inout id_name text, inout id_type text)
language plpgsql immutable set search_path = '' as $$
begin
  name := btrim(coalesce(name, ''));
  about := btrim(coalesce(about, ''));
  why := btrim(coalesce(why, ''));
  link := nullif(btrim(coalesce(link, '')), '');
  id_name := btrim(coalesce(id_name, ''));
  if char_length(name) not between 1 and 50 then raise exception 'invalid_name'; end if;
  if kind is null or kind not in ('shop', 'school', 'club', 'creator', 'news', 'other')
      or char_length(about) not between 30 and 300
      or char_length(why) not between 30 and 300
      or (link is not null and (char_length(link) > 200 or link !~ '^https?://\S{3,}$'))
      or char_length(id_name) not between 2 and 80
      or id_type is null or id_type not in ('citizenship', 'passport', 'licence', 'national_id') then
    raise exception 'invalid_input';
  end if;
end $$;

-- Queues an application's ID photos for deletion and forgets them.
create function private.forget_id_photos(request uuid) returns void
language plpgsql security definer set search_path = '' as $$
begin
  insert into private.id_photo_deletions (path)
    select p from private.channel_requests r, unnest(array[r.id_front, r.id_back]) p
    where r.id = request and p is not null
    on conflict do nothing;
  update private.channel_requests r set id_front = null, id_back = null where r.id = request;
end $$;

-- Applying ------------------------------------------------------------------------------------------------------------
create or replace function private.apply_channel(name text, about text) returns uuid
language plpgsql security definer set search_path = '' as $$
begin
  raise exception 'update_required';
end $$;

create function private.apply_channel_v2(name text, kind text, about text, why text, link text,
  id_name text, id_type text, id_front text, id_back text) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  request uuid;
  c record;
begin
  select * into c from private.clean_application(name, kind, about, why, link, id_name, id_type);
  if exists (select 1 from private.channel_requests r where r.user_id = uid and r.status in ('pending', 'needs_more')) then
    raise exception 'already_applied';
  end if;
  id_back := nullif(id_back, '');
  if id_front is null or not private.id_photo_ok(uid, id_front, null)
      or (id_back is not null and (id_back = id_front or not private.id_photo_ok(uid, id_back, null))) then
    raise exception 'invalid_file';
  end if;
  perform private.check_rate(uid, 'apply_channel', 3, interval '1 day');
  insert into private.channel_requests (user_id, name, about, kind, why, link, id_name, id_type, id_front, id_back, consent_at)
    values (uid, c.name, c.about, c.kind, c.why, c.link, c.id_name, c.id_type, id_front, id_back, now())
    returning id into request;
  perform private.relay_say(uid,
    'Thanks, we got your request for the channel "' || c.name || '". A person on the Relay team will look at it soon. '
      || 'Your ID photos are only for this review and are deleted once it is decided.',
    jsonb_build_object('k', 'system', 'channel_request', request));
  return request;
end $$;

-- After Relay asked for more. A null photo keeps the current one; an empty back removes it.
create function private.resubmit_channel(request uuid, name text, kind text, about text, why text, link text,
  id_name text, id_type text, id_front text, id_back text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  r private.channel_requests;
  c record;
  front text;
  back text;
begin
  select x.* into r from private.channel_requests x where x.id = request and x.user_id = uid for update;
  if not found then raise exception 'not_found'; end if;
  if r.status <> 'needs_more' then raise exception 'not_open'; end if;
  select * into c from private.clean_application(name, kind, about, why, link, id_name, id_type);
  front := coalesce(id_front, r.id_front);
  back := case when id_back = '' then null when id_back is null then r.id_back else id_back end;
  if front is null or not private.id_photo_ok(uid, front, request)
      or (back is not null and (back = front or not private.id_photo_ok(uid, back, request))) then
    raise exception 'invalid_file';
  end if;
  perform private.check_rate(uid, 'resubmit_channel', 6, interval '1 day');
  insert into private.id_photo_deletions (path)
    select p from unnest(array[r.id_front, r.id_back]) p
    where p is not null and p is distinct from front and p is distinct from back
    on conflict do nothing;
  update private.channel_requests x set name = c.name, about = c.about, kind = c.kind, why = c.why, link = c.link,
      id_name = c.id_name, id_type = c.id_type, id_front = front, id_back = back, status = 'pending', reason = null,
      consent_at = now(), submitted_at = now()
    where x.id = request;
  perform private.relay_say(uid,
    'Thanks, we got the update for "' || c.name || '". A person on the Relay team will look at it again soon.',
    jsonb_build_object('k', 'system', 'channel_request', request));
end $$;

create function private.my_channel_request_v2()
returns table (id uuid, name text, about text, status text, reason text, channel_id uuid, created_at timestamptz,
  kind text, why text, link text, id_name text, id_type text)
language sql stable security definer set search_path = '' as $$
  select r.id, r.name, r.about, r.status, r.reason, r.channel_id, r.created_at, r.kind, r.why, r.link, r.id_name, r.id_type
  from private.channel_requests r where r.user_id = private.require_user() order by r.created_at desc limit 1
$$;

-- Reviewing -----------------------------------------------------------------------------------------------------------
create function private.relay_admin_channel_requests_v2(wanted text)
returns table (id uuid, user_id uuid, username text, display_name text, avatar_path text, friends int, joined_at timestamptz,
  name text, kind text, about text, why text, link text, id_name text, id_type text, id_front text, id_back text,
  status text, reason text, created_at timestamptz)
language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_relay_admin_for('channels');
  return query select r.id, r.user_id, p.username, p.display_name, p.avatar_path,
      (select count(*)::int from private.friends f where f.a = r.user_id or f.b = r.user_id), p.created_at,
      r.name, r.kind, r.about, r.why, r.link, r.id_name, r.id_type,
      case when r.status in ('pending', 'needs_more') then r.id_front end,
      case when r.status in ('pending', 'needs_more') then r.id_back end,
      r.status, r.reason, r.created_at
    from private.channel_requests r join public.profiles p on p.id = r.user_id
    where r.status = coalesce(nullif(wanted, ''), 'pending')
    order by r.created_at limit 200;
end $$;

create function private.relay_admin_channel_more(request uuid, words text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin_for('channels');
  r private.channel_requests;
begin
  words := btrim(coalesce(words, ''));
  if char_length(words) not between 1 and 300 then raise exception 'invalid_input'; end if;
  select x.* into r from private.channel_requests x where x.id = request for update;
  if not found then raise exception 'not_found'; end if;
  if r.user_id = admin then raise exception 'own_application'; end if;
  if r.status <> 'pending' then raise exception 'already_decided'; end if;
  update private.channel_requests x set status = 'needs_more', reason = words, asked_more_at = now() where x.id = request;
  perform private.relay_say(r.user_id,
    'Relay needs a bit more for your channel "' || r.name || '": ' || words || ' Open Chats ⋯ → Channels to send it.',
    jsonb_build_object('k', 'system', 'channel_request', request));
  insert into private.relay_audit (actor, action, target_user, details)
    values (admin, 'channel_asked_more', r.user_id, jsonb_build_object('request', request));
end $$;

-- Deciding: open applications only, never your own, and the ID photos go either way.
do $$
declare
  fn regprocedure := 'private.relay_admin_decide_channel(uuid, boolean, text)'::regprocedure;
  before text := pg_get_functiondef(fn);
  after text := replace(before,
    'if r.status <> ''pending'' then raise exception ''already_decided''; end if;',
    'if r.status not in (''pending'', ''needs_more'') then raise exception ''already_decided''; end if;
  if r.user_id = admin then raise exception ''own_application''; end if;
  perform private.forget_id_photos(request);');
begin
  -- channel_requests now has a why column too, so the reason names the parameter.
  after := replace(after, 'reason = left(why, 300)', 'reason = left(relay_admin_decide_channel.why, 300)');
  if after = before or position('relay_admin_decide_channel.why' in after) = 0 then
    raise exception 'relay_admin_decide_channel did not change';
  end if;
  execute after;
end $$;

-- Open for 30 days without a decision: closed, photos forgotten.
create function private.expire_channel_requests() returns integer
language plpgsql security definer set search_path = '' as $$
declare
  r record;
  closed integer := 0;
begin
  for r in select x.id, x.user_id, x.name from private.channel_requests x
      where x.status in ('pending', 'needs_more') and x.submitted_at < now() - interval '30 days'
      for update skip locked loop
    perform private.forget_id_photos(r.id);
    update private.channel_requests x set status = 'rejected', reason = 'It waited too long — please apply again.',
      decided_at = now() where x.id = r.id;
    perform private.relay_say(r.user_id,
      'Your request for the channel "' || r.name || '" waited too long, so we closed it. You can apply again.',
      jsonb_build_object('k', 'system', 'channel_request', r.id));
    closed := closed + 1;
  end loop;
  return closed;
end $$;
select cron.schedule('channel-requests-expire', '29 3 * * *', $$ select private.expire_channel_requests() $$);

-- Storage ----------------------------------------------------------------------------------------------------------------
create function private.can_read_id_photo(object_name text) returns boolean
language sql stable security definer set search_path = '' as $$
  select (select auth.uid()) is not null
    and private.relay_admin_can((select auth.uid()), 'channels')
    and exists (select 1 from private.channel_requests r
      where r.status in ('pending', 'needs_more') and (r.id_front = object_name or r.id_back = object_name))
$$;

create policy "applicants add ID photos" on storage.objects for insert to authenticated
  with check (bucket_id = 'relay-ids' and (storage.foldername(name))[1] = (select auth.uid())::text);
create policy "channel reviewers read ID photos" on storage.objects for select to authenticated
  using (bucket_id = 'relay-ids' and private.can_read_id_photo(name));

-- For the storage-cleanup function: queued photos, and uploads a day old that no open application uses.
create function private.id_files_to_remove(batch int) returns table (path text)
language sql stable security definer set search_path = '' as $$
  (select d.path from private.id_photo_deletions d order by d.at limit batch)
  union
  (select o.name from storage.objects o
    where o.bucket_id = 'relay-ids' and o.created_at < now() - interval '1 day'
      and not exists (select 1 from private.channel_requests r
        where r.status in ('pending', 'needs_more') and (r.id_front = o.name or r.id_back = o.name))
    limit batch)
$$;
create function private.id_files_removed(paths text[]) returns void
language sql security definer set search_path = '' as $$
  delete from private.id_photo_deletions d where d.path = any (paths);
$$;

-- Public names ------------------------------------------------------------------------------------------------------------
create function public.apply_channel_v2(name text, kind text, about text, why text, link text,
  id_name text, id_type text, id_front text, id_back text) returns uuid
language sql security invoker set search_path = '' as $$ select private.apply_channel_v2($1, $2, $3, $4, $5, $6, $7, $8, $9) $$;
create function public.resubmit_channel(request_id uuid, name text, kind text, about text, why text, link text,
  id_name text, id_type text, id_front text, id_back text) returns void
language sql security invoker set search_path = '' as $$ select private.resubmit_channel($1, $2, $3, $4, $5, $6, $7, $8, $9, $10) $$;
create function public.my_channel_request_v2()
returns table (id uuid, name text, about text, status text, reason text, channel_id uuid, created_at timestamptz,
  kind text, why text, link text, id_name text, id_type text)
language sql stable security invoker set search_path = '' as $$ select * from private.my_channel_request_v2() $$;
create function public.relay_admin_channel_requests_v2(wanted text)
returns table (id uuid, user_id uuid, username text, display_name text, avatar_path text, friends int, joined_at timestamptz,
  name text, kind text, about text, why text, link text, id_name text, id_type text, id_front text, id_back text,
  status text, reason text, created_at timestamptz)
language sql stable security invoker set search_path = '' as $$ select * from private.relay_admin_channel_requests_v2($1) $$;
create function public.relay_admin_channel_more(request_id uuid, why text) returns void
language sql security invoker set search_path = '' as $$ select private.relay_admin_channel_more($1, $2) $$;
create function public.id_files_to_remove(batch int) returns table (path text)
language sql stable security invoker set search_path = '' as $$ select * from private.id_files_to_remove($1) $$;
create function public.id_files_removed(paths text[]) returns void
language sql security invoker set search_path = '' as $$ select private.id_files_removed($1) $$;

-- Grants -------------------------------------------------------------------------------------------------------------------
revoke execute on function
  private.id_photo_ok(uuid, text, uuid), private.clean_application(text, text, text, text, text, text, text),
  private.forget_id_photos(uuid), private.apply_channel_v2(text, text, text, text, text, text, text, text, text),
  private.resubmit_channel(uuid, text, text, text, text, text, text, text, text, text), private.my_channel_request_v2(),
  private.relay_admin_channel_requests_v2(text), private.relay_admin_channel_more(uuid, text), private.expire_channel_requests(),
  private.can_read_id_photo(text), private.id_files_to_remove(int), private.id_files_removed(text[]),
  public.apply_channel_v2(text, text, text, text, text, text, text, text, text),
  public.resubmit_channel(uuid, text, text, text, text, text, text, text, text, text), public.my_channel_request_v2(),
  public.relay_admin_channel_requests_v2(text), public.relay_admin_channel_more(uuid, text),
  public.id_files_to_remove(int), public.id_files_removed(text[])
from public, anon, authenticated;
grant execute on function
  private.apply_channel_v2(text, text, text, text, text, text, text, text, text),
  private.resubmit_channel(uuid, text, text, text, text, text, text, text, text, text), private.my_channel_request_v2(),
  private.relay_admin_channel_requests_v2(text), private.relay_admin_channel_more(uuid, text), private.can_read_id_photo(text),
  public.apply_channel_v2(text, text, text, text, text, text, text, text, text),
  public.resubmit_channel(uuid, text, text, text, text, text, text, text, text, text), public.my_channel_request_v2(),
  public.relay_admin_channel_requests_v2(text), public.relay_admin_channel_more(uuid, text)
to authenticated;
grant execute on function
  private.id_files_to_remove(int), private.id_files_removed(text[]), public.id_files_to_remove(int), public.id_files_removed(text[])
to service_role;
