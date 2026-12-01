-- Push notifications. A push is queued in the same transaction as the change it announces, so it can be
-- neither lost nor sent for something that was not saved. The push-dispatch Edge Function sends it.

create extension if not exists pg_net with schema extensions;
create extension if not exists pg_cron with schema pg_catalog;

-- Devices ------------------------------------------------------------------------------------------
create table private.devices (
  fid text primary key check (char_length(fid) between 8 and 200),
  user_id uuid not null references auth.users (id) on delete cascade,
  model text not null default '' check (char_length(model) <= 100),
  app_version text not null default '' check (char_length(app_version) <= 50),
  notifications_enabled boolean not null default true,
  updated_at timestamptz not null default now()
);
create index devices_user on private.devices (user_id);
alter table private.devices enable row level security;

create function private.register_device(new_fid text, new_model text, new_version text, enabled boolean) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if new_fid is null or char_length(new_fid) not between 8 and 200 then raise exception 'invalid_device'; end if;
  perform private.check_rate(uid, 'register_device', 60, interval '1 hour');
  -- Registering moves a device to whoever is signed in on it now.
  insert into private.devices (fid, user_id, model, app_version, notifications_enabled, updated_at)
    values (new_fid, uid, left(coalesce(new_model, ''), 100), left(coalesce(new_version, ''), 50), coalesce(enabled, true), now())
    on conflict (fid) do update set user_id = excluded.user_id, model = excluded.model,
      app_version = excluded.app_version, notifications_enabled = excluded.notifications_enabled, updated_at = now();
  -- At most ten devices; the oldest go first.
  delete from private.devices d where d.user_id = uid and d.fid not in (
    select k.fid from private.devices k where k.user_id = uid order by k.updated_at desc limit 10);
end $$;

create function private.unregister_device(old_fid text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := (select auth.uid());
begin
  if uid is null then raise exception 'not_signed_in'; end if;
  delete from private.devices d where d.fid = old_fid and d.user_id = uid;
end $$;

-- Outbox -------------------------------------------------------------------------------------------
create table private.push_outbox (
  id bigint generated always as identity primary key,
  kind text not null check (kind in ('message', 'unsent', 'read')),
  recipient_id uuid not null references auth.users (id) on delete cascade,
  payload jsonb not null,
  dedupe_key text not null unique,
  attempts int not null default 0,
  not_before timestamptz not null default now(),
  created_at timestamptz not null default now(),
  done_at timestamptz
);
create index push_outbox_waiting on private.push_outbox (not_before) where done_at is null;
create index push_outbox_recipient on private.push_outbox (recipient_id);
alter table private.push_outbox enable row level security;

create function private.queue_message_push() returns trigger
language plpgsql security definer set search_path = '' as $$
declare
  sender public.profiles;
begin
  select p.* into sender from public.profiles p where p.id = new.sender_id;
  insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
    select 'message', m.user_id, jsonb_build_object(
        'conversationId', new.conversation_id, 'messageId', new.id, 'senderId', new.sender_id,
        'senderName', coalesce(nullif(sender.display_name, ''), sender.username, ''),
        'preview', case when s.show_preview then left(coalesce(new.text, ''), 300) else '' end,
        'sentAt', (extract(epoch from new.sent_at) * 1000)::bigint::text),
      'message:' || new.id || ':' || m.user_id
    from private.conversation_members m
    join public.user_settings s on s.user_id = m.user_id
    where m.conversation_id = new.conversation_id and m.user_id is distinct from new.sender_id
      and s.notify_messages and (m.muted_until is null or m.muted_until <= now())
      and not private.is_blocked_between(new.sender_id, m.user_id)
      and exists (select 1 from private.devices d where d.user_id = m.user_id)
    on conflict (dedupe_key) do nothing;
  return null;
end $$;
create trigger message_push after insert on private.messages
  for each row execute function private.queue_message_push();

-- An unsent message must also leave the notification shade, and must not be announced late.
create function private.queue_unsent_push() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  update private.push_outbox o set done_at = now()
    where o.done_at is null and o.dedupe_key like 'message:' || new.id || ':%';
  insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
    select 'unsent', m.user_id, jsonb_build_object('conversationId', new.conversation_id, 'messageId', new.id),
      'unsent:' || new.id || ':' || m.user_id
    from private.conversation_members m
    where m.conversation_id = new.conversation_id and m.user_id is distinct from new.sender_id
      and exists (select 1 from private.devices d where d.user_id = m.user_id)
    on conflict (dedupe_key) do nothing;
  return null;
end $$;
create trigger unsent_push after update on private.messages
  for each row when (old.deleted_at is null and new.deleted_at is not null)
  execute function private.queue_unsent_push();

-- Reading on one device clears the notification on the others.
create function private.queue_read_push() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if (select count(*) from private.devices d where d.user_id = new.user_id) > 1 then
    insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
      values ('read', new.user_id, jsonb_build_object('conversationId', new.conversation_id),
        'read:' || new.conversation_id || ':' || new.user_id || ':' || new.last_read_seq)
      on conflict (dedupe_key) do nothing;
  end if;
  return null;
end $$;
create trigger read_push after update on private.conversation_members
  for each row when (old.last_read_seq < new.last_read_seq) execute function private.queue_read_push();

-- Dispatch -----------------------------------------------------------------------------------------
-- Calls push-dispatch with its own secret. It does nothing until both secrets are in Vault.
create function private.poke_dispatch() returns void
language plpgsql security definer set search_path = '' as $$
declare
  url text := (select s.decrypted_secret from vault.decrypted_secrets s where s.name = 'push_url');
  secret text := (select s.decrypted_secret from vault.decrypted_secrets s where s.name = 'push_hook_secret');
begin
  if url is null or secret is null then return; end if;
  perform net.http_post(url := url, body := '{}'::jsonb,
    headers := jsonb_build_object('content-type', 'application/json', 'x-hook-secret', secret));
end $$;

create function private.poke_after_queue() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  perform private.poke_dispatch();
  return null;
exception when others then
  -- The sweep will send it. A notification problem must never stop a message.
  return null;
end $$;
create trigger poke_dispatch after insert on private.push_outbox
  for each statement execute function private.poke_after_queue();

-- Takes a batch. A taken push is retried later unless it is finished, so a crash loses nothing.
create function private.claim_pushes(batch int) returns table (id bigint, kind text, recipient_id uuid, payload jsonb, fids text[])
language sql security definer set search_path = '' as $$
  with taken as (
    select o.id from private.push_outbox o
    where o.done_at is null and o.not_before <= now()
    order by o.id limit least(greatest(batch, 1), 100) for update skip locked
  ), marked as (
    update private.push_outbox o
      set attempts = o.attempts + 1, not_before = now() + (interval '20 seconds' * power(2, least(o.attempts, 6)))
      from taken where o.id = taken.id
      returning o.id, o.kind, o.recipient_id, o.payload
  )
  select m.id, m.kind, m.recipient_id, m.payload, array(
    select d.fid from private.devices d
    where d.user_id = m.recipient_id and d.notifications_enabled and d.updated_at > now() - interval '60 days')
  from marked m order by m.id
$$;

create function private.finish_push(push_id bigint, gone_fids text[]) returns void
language sql security definer set search_path = '' as $$
  update private.push_outbox o set done_at = now() where o.id = push_id;
  delete from private.devices d where d.fid = any (coalesce(gone_fids, '{}'));
$$;

-- What the app calls -------------------------------------------------------------------------------
create function public.register_device(fid text, model text, app_version text, notifications_enabled boolean) returns void
language sql security invoker set search_path = '' as $$ select private.register_device($1, $2, $3, $4) $$;
create function public.unregister_device(fid text) returns void
language sql security invoker set search_path = '' as $$ select private.unregister_device($1) $$;

-- What the Edge Function calls
create function public.claim_pushes(batch int) returns table (id bigint, kind text, recipient_id uuid, payload jsonb, fids text[])
language sql security invoker set search_path = '' as $$ select * from private.claim_pushes($1) $$;
create function public.finish_push(push_id bigint, gone_fids text[]) returns void
language sql security invoker set search_path = '' as $$ select private.finish_push($1, $2) $$;

revoke execute on function
  private.register_device(text, text, text, boolean), private.unregister_device(text), private.queue_message_push(),
  private.queue_unsent_push(), private.queue_read_push(), private.poke_dispatch(), private.poke_after_queue(),
  private.claim_pushes(int), private.finish_push(bigint, text[]),
  public.claim_pushes(int), public.finish_push(bigint, text[]),
  public.register_device(text, text, text, boolean), public.unregister_device(text)
from public, anon, authenticated;
grant execute on function
  private.register_device(text, text, text, boolean), private.unregister_device(text),
  public.register_device(text, text, text, boolean), public.unregister_device(text)
to authenticated;
-- Only the server may hand out or finish pushes.
grant usage on schema private to service_role;
grant execute on function private.claim_pushes(int), private.finish_push(bigint, text[]),
  public.claim_pushes(int), public.finish_push(bigint, text[]) to service_role;

-- Schedules ----------------------------------------------------------------------------------------
select cron.schedule('push-sweep', '30 seconds', $$
  select private.poke_dispatch() where exists (
    select 1 from private.push_outbox o where o.done_at is null and o.not_before <= now())
$$);
select cron.schedule('daily-cleanup', '17 3 * * *', $$
  -- Hours-old pushes help nobody.
  delete from private.push_outbox where created_at < now() - interval '2 days';
  delete from private.rate_events where at < now() - interval '2 days';
  delete from private.devices where updated_at < now() - interval '60 days';
  delete from private.conversations c where not exists (
    select 1 from private.conversation_members m where m.conversation_id = c.id);
$$);
