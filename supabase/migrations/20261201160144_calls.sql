-- Audio and video calls. The database holds who is calling whom and passes the connection details between the
-- two devices. Sound and picture never come here: they go from phone to phone, encrypted by WebRTC.

create table private.calls (
  id uuid primary key,
  conversation_id uuid not null references private.conversations (id) on delete cascade,
  caller_id uuid not null references auth.users (id) on delete cascade,
  callee_id uuid not null references auth.users (id) on delete cascade,
  caller_device text not null check (char_length(caller_device) between 8 and 100),
  callee_device text check (char_length(callee_device) between 8 and 100),
  video boolean not null,
  state text not null default 'ringing' check (state in ('ringing', 'accepted', 'ended')),
  outcome text check (outcome in ('completed', 'missed', 'declined', 'cancelled', 'busy', 'failed')),
  created_at timestamptz not null default now(),
  accepted_at timestamptz,
  ended_at timestamptz,
  -- While ringing: when it stops. Once accepted: pushed forward by both devices.
  expires_at timestamptz not null,
  check (caller_id <> callee_id),
  check ((state = 'ended') = (outcome is not null))
);
create index calls_caller on private.calls (caller_id, created_at desc);
create index calls_callee on private.calls (callee_id, created_at desc);
create index calls_conversation on private.calls (conversation_id);
create index calls_live on private.calls (expires_at) where state <> 'ended';
alter table private.calls enable row level security;

create table private.call_signals (
  id bigint generated always as identity primary key,
  call_id uuid not null references private.calls (id) on delete cascade,
  sender_id uuid not null references auth.users (id) on delete cascade,
  kind text not null check (kind in ('offer', 'answer', 'candidate', 'restart')),
  payload text not null check (char_length(payload) <= 60000)
);
create index call_signals_call on private.call_signals (call_id, id);
create index call_signals_sender on private.call_signals (sender_id);
alter table private.call_signals enable row level security;

create type public.call_card as (
  id uuid, conversation_id uuid, caller_id uuid, callee_id uuid, caller_device text, callee_device text,
  video boolean, state text, outcome text, created_at timestamptz, accepted_at timestamptz, ended_at timestamptz,
  peer_username text, peer_display_name text, peer_avatar_path text
);
create function private.call_card(c private.calls, uid uuid) returns public.call_card
language sql stable security definer set search_path = '' as $$
  select (c.id, c.conversation_id, c.caller_id, c.callee_id, c.caller_device, c.callee_device,
    c.video, c.state, c.outcome, c.created_at, c.accepted_at, c.ended_at,
    p.username, p.display_name, p.avatar_path)::public.call_card
  from (select case when c.caller_id = uid then c.callee_id else c.caller_id end as other) o
  left join public.profiles p on p.id = o.other
$$;

-- Tells both people's devices to look. Carries no content.
create function private.call_hint(c private.calls, event text) returns void
language plpgsql security definer set search_path = '' as $$
begin
  perform realtime.send(jsonb_build_object('call_id', c.id), event, 'user:' || c.caller_id, true);
  perform realtime.send(jsonb_build_object('call_id', c.id), event, 'user:' || c.callee_id, true);
end $$;

-- A caller and callee must not both be free at the same moment for two different calls.
create function private.lock_callers(a uuid, b uuid) returns void
language plpgsql security definer set search_path = '' as $$
begin
  perform pg_advisory_xact_lock(hashtextextended(least(a, b)::text || ':call', 0));
  perform pg_advisory_xact_lock(hashtextextended(greatest(a, b)::text || ':call', 0));
end $$;

create function private.finish_call(c private.calls, result text) returns private.calls
language plpgsql security definer set search_path = '' as $$
declare
  saved private.calls;
begin
  update private.calls x set state = 'ended', outcome = result, ended_at = now()
    where x.id = c.id and x.state <> 'ended' returning * into saved;
  if not found then
    select x.* into saved from private.calls x where x.id = c.id;
    return saved;
  end if;
  -- The connection details hold network addresses, and nothing needs them now.
  delete from private.call_signals s where s.call_id = c.id;
  perform private.call_hint(saved, 'call');
  return saved;
end $$;

create function private.expire_calls() returns void
language plpgsql security definer set search_path = '' as $$
declare
  late private.calls;
begin
  for late in select c.* from private.calls c
      where c.state <> 'ended' and c.expires_at < now() for update skip locked loop
    perform private.finish_call(late, case when late.state = 'ringing' then 'missed' else 'failed' end);
  end loop;
end $$;

create function private.live_call_of(uid uuid) returns private.calls
language sql stable security definer set search_path = '' as $$
  select c.* from private.calls c
  where c.state <> 'ended' and c.expires_at >= now() and (c.caller_id = uid or c.callee_id = uid)
  order by c.created_at desc limit 1
$$;

create function private.start_call(call uuid, other uuid, with_video boolean, device text) returns public.call_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  conversation uuid;
  live private.calls;
  saved private.calls;
begin
  if call is null or with_video is null or device is null or char_length(device) not between 8 and 100 then
    raise exception 'invalid_call';
  end if;
  -- Also refuses yourself, strangers without a profile, and anyone blocked.
  conversation := private.open_direct_conversation(other);
  perform private.lock_callers(uid, other);
  select c.* into saved from private.calls c where c.id = call;
  if found then
    if saved.caller_id <> uid then raise exception 'invalid_call'; end if;
    return private.call_card(saved, uid);
  end if;
  perform private.expire_calls();

  live := private.live_call_of(uid);
  if live.id is not null then
    -- Both called each other: there is one call, and it is already ringing here.
    if live.state = 'ringing' and live.caller_id = other then return private.call_card(live, uid); end if;
    raise exception 'in_call';
  end if;
  perform private.check_rate(uid, 'start_call', 30, interval '10 minutes');

  live := private.live_call_of(other);
  insert into private.calls (id, conversation_id, caller_id, callee_id, caller_device, video, state, outcome, ended_at, expires_at)
    values (call, conversation, uid, other, device, with_video,
      case when live.id is null then 'ringing' else 'ended' end,
      case when live.id is null then null else 'busy' end,
      case when live.id is null then null else now() end, now() + interval '45 seconds')
    returning * into saved;
  perform private.call_hint(saved, 'call');
  return private.call_card(saved, uid);
end $$;

-- Locks the call and checks the caller belongs to it.
create function private.require_call(call uuid, uid uuid) returns private.calls
language plpgsql security definer set search_path = '' as $$
declare
  found_call private.calls;
begin
  select c.* into found_call from private.calls c
    where c.id = call and (c.caller_id = uid or c.callee_id = uid) for update;
  if not found then raise exception 'not_found'; end if;
  return found_call;
end $$;

create function private.accept_call(call uuid, device text) returns public.call_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  c private.calls := private.require_call(call, uid);
begin
  if device is null or char_length(device) not between 8 and 100 then raise exception 'invalid_call'; end if;
  if c.callee_id <> uid then raise exception 'not_allowed'; end if;
  if c.state = 'accepted' and c.callee_device = device then return private.call_card(c, uid); end if;
  -- Answered on another device, or over.
  if c.state <> 'ringing' or c.expires_at < now() then raise exception 'call_over'; end if;
  update private.calls x set state = 'accepted', callee_device = device, accepted_at = now(),
    expires_at = now() + interval '90 seconds' where x.id = c.id returning * into c;
  perform private.call_hint(c, 'call');
  return private.call_card(c, uid);
end $$;

create function private.end_call(call uuid, failed boolean) returns public.call_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  c private.calls := private.require_call(call, uid);
begin
  if c.state = 'ringing' then
    c := private.finish_call(c, case when coalesce(failed, false) then 'failed'
      when c.caller_id = uid then 'cancelled' else 'declined' end);
  elsif c.state = 'accepted' then
    c := private.finish_call(c, case when coalesce(failed, false) then 'failed' else 'completed' end);
  end if;
  return private.call_card(c, uid);
end $$;

create function private.call_alive(call uuid) returns public.call_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  c private.calls := private.require_call(call, uid);
begin
  if c.state = 'accepted' and c.expires_at >= now() and c.accepted_at > now() - interval '12 hours' then
    update private.calls x set expires_at = now() + interval '90 seconds' where x.id = c.id returning * into c;
  elsif c.state <> 'ended' and c.expires_at < now() then
    c := private.finish_call(c, case when c.state = 'ringing' then 'missed' else 'failed' end);
  end if;
  return private.call_card(c, uid);
end $$;

create function private.send_signal(call uuid, signal text, body text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  c private.calls := private.require_call(call, uid);
begin
  if c.state = 'ended' then raise exception 'call_over'; end if;
  -- Nothing from someone who has not answered.
  if c.state = 'ringing' and c.caller_id <> uid then raise exception 'not_allowed'; end if;
  if signal is null or signal not in ('offer', 'answer', 'candidate', 'restart')
    or body is null or char_length(body) > 60000 then raise exception 'invalid_call'; end if;
  if (select count(*) from private.call_signals s where s.call_id = call and s.sender_id = uid) >= 1000 then
    raise exception 'rate_limited';
  end if;
  insert into private.call_signals (call_id, sender_id, kind, payload) values (call, uid, signal, body);
  perform realtime.send(jsonb_build_object('call_id', c.id), 'signal',
    'user:' || case when c.caller_id = uid then c.callee_id else c.caller_id end, true);
end $$;

-- What the other person sent. The callee gets nothing before answering: it holds the caller's network address.
create function private.get_signals(call uuid, after bigint) returns table (id bigint, kind text, payload text)
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  c private.calls;
begin
  select x.* into c from private.calls x where x.id = call and (x.caller_id = uid or x.callee_id = uid);
  if not found then raise exception 'not_found'; end if;
  if c.state <> 'accepted' then return; end if;
  return query select s.id, s.kind, s.payload from private.call_signals s
    where s.call_id = call and s.sender_id <> uid and s.id > coalesce(after, 0) order by s.id limit 200;
end $$;

create function private.get_live_call() returns setof public.call_card
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  c private.calls := private.live_call_of(uid);
begin
  if c.id is not null then return next private.call_card(c, uid); end if;
end $$;

create function private.get_call(call uuid) returns setof public.call_card
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return query select (private.call_card(c, uid)).* from private.calls c
    where c.id = call and (c.caller_id = uid or c.callee_id = uid);
end $$;

create function private.get_calls(max_rows int) returns setof public.call_card
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return query select (private.call_card(c, uid)).* from (
      (select x.* from private.calls x where x.caller_id = uid and x.state = 'ended' order by x.created_at desc limit 100)
      union all
      (select x.* from private.calls x where x.callee_id = uid and x.state = 'ended' order by x.created_at desc limit 100)
    ) k join private.calls c on c.id = k.id
    order by c.created_at desc limit least(greatest(coalesce(max_rows, 100), 1), 100);
end $$;

-- Blocking someone hangs up on them.
create function private.end_calls_on_block() returns trigger
language plpgsql security definer set search_path = '' as $$
declare
  c private.calls;
begin
  for c in select x.* from private.calls x where x.state <> 'ended'
      and ((x.caller_id = new.blocker_id and x.callee_id = new.blocked_id)
        or (x.caller_id = new.blocked_id and x.callee_id = new.blocker_id)) for update loop
    perform private.finish_call(c, case when c.state = 'accepted' then 'completed'
      when c.caller_id = new.blocker_id then 'cancelled' else 'declined' end);
  end loop;
  return null;
end $$;
create trigger end_calls_on_block after insert on public.blocks
  for each row execute function private.end_calls_on_block();

-- Notifications ------------------------------------------------------------------------------------
alter table private.push_outbox drop constraint push_outbox_kind_check;
alter table private.push_outbox add constraint push_outbox_kind_check
  check (kind in ('message', 'unsent', 'read', 'call', 'call_over'));

create function private.queue_call_push() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if not exists (select 1 from private.devices d where d.user_id = new.callee_id) then return null; end if;
  if tg_op = 'INSERT' then
    insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
      select 'call', new.callee_id, jsonb_build_object('callId', new.id, 'conversationId', new.conversation_id,
          'callerId', new.caller_id, 'video', new.video::text, 'missed', (new.state = 'ended')::text,
          'callerName', coalesce(nullif(p.display_name, ''), p.username, ''),
          'expiresAt', (extract(epoch from new.expires_at) * 1000)::bigint::text),
        'call:' || new.id
      from public.profiles p join public.user_settings s on s.user_id = new.callee_id
      where p.id = new.caller_id and s.notify_calls
      on conflict (dedupe_key) do nothing;
  else
    -- Stop ringing: answered here or elsewhere, or over.
    update private.push_outbox o set done_at = now() where o.done_at is null and o.dedupe_key = 'call:' || new.id;
    insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
      select 'call_over', new.callee_id, jsonb_build_object('callId', new.id, 'conversationId', new.conversation_id,
          'callerId', new.caller_id, 'video', new.video::text, 'outcome', coalesce(new.outcome, 'answered'),
          'callerName', coalesce(nullif(p.display_name, ''), p.username, '')),
        'call_over:' || new.id
      from public.profiles p join public.user_settings s on s.user_id = new.callee_id
      where p.id = new.caller_id and s.notify_calls
      on conflict (dedupe_key) do nothing;
  end if;
  return null;
end $$;
create trigger call_push after insert on private.calls for each row execute function private.queue_call_push();
create trigger call_over_push after update on private.calls
  for each row when (old.state = 'ringing' and new.state <> 'ringing') execute function private.queue_call_push();

-- What the app calls -------------------------------------------------------------------------------
create function public.start_call(call_id uuid, user_id uuid, video boolean, device text) returns setof public.call_card
language sql security invoker set search_path = '' as $$ select * from private.start_call($1, $2, $3, $4) $$;
create function public.accept_call(call_id uuid, device text) returns setof public.call_card
language sql security invoker set search_path = '' as $$ select * from private.accept_call($1, $2) $$;
create function public.end_call(call_id uuid, failed boolean default false) returns setof public.call_card
language sql security invoker set search_path = '' as $$ select * from private.end_call($1, $2) $$;
create function public.call_alive(call_id uuid) returns setof public.call_card
language sql security invoker set search_path = '' as $$ select * from private.call_alive($1) $$;
create function public.send_signal(call_id uuid, kind text, payload text) returns void
language sql security invoker set search_path = '' as $$ select private.send_signal($1, $2, $3) $$;
create function public.get_signals(call_id uuid, after_id bigint) returns table (id bigint, kind text, payload text)
language sql security invoker set search_path = '' as $$ select * from private.get_signals($1, $2) $$;
create function public.get_live_call() returns setof public.call_card
language sql security invoker set search_path = '' as $$ select * from private.get_live_call() $$;
create function public.get_call(call_id uuid) returns setof public.call_card
language sql security invoker set search_path = '' as $$ select * from private.get_call($1) $$;
create function public.get_calls(max_rows int) returns setof public.call_card
language sql security invoker set search_path = '' as $$ select * from private.get_calls($1) $$;

revoke execute on function
  private.call_card(private.calls, uuid), private.call_hint(private.calls, text), private.lock_callers(uuid, uuid),
  private.finish_call(private.calls, text), private.expire_calls(), private.live_call_of(uuid),
  private.require_call(uuid, uuid), private.end_calls_on_block(), private.queue_call_push(),
  private.start_call(uuid, uuid, boolean, text), private.accept_call(uuid, text), private.end_call(uuid, boolean),
  private.call_alive(uuid), private.send_signal(uuid, text, text), private.get_signals(uuid, bigint),
  private.get_live_call(), private.get_call(uuid), private.get_calls(int),
  public.start_call(uuid, uuid, boolean, text), public.accept_call(uuid, text), public.end_call(uuid, boolean),
  public.call_alive(uuid), public.send_signal(uuid, text, text), public.get_signals(uuid, bigint),
  public.get_live_call(), public.get_call(uuid), public.get_calls(int)
from public, anon, authenticated;
grant execute on function
  private.start_call(uuid, uuid, boolean, text), private.accept_call(uuid, text), private.end_call(uuid, boolean),
  private.call_alive(uuid), private.send_signal(uuid, text, text), private.get_signals(uuid, bigint),
  private.get_live_call(), private.get_call(uuid), private.get_calls(int),
  public.start_call(uuid, uuid, boolean, text), public.accept_call(uuid, text), public.end_call(uuid, boolean),
  public.call_alive(uuid), public.send_signal(uuid, text, text), public.get_signals(uuid, bigint),
  public.get_live_call(), public.get_call(uuid), public.get_calls(int)
to authenticated;

select cron.schedule('expire-calls', '10 seconds', $$ select private.expire_calls() $$);
select cron.schedule('call-cleanup', '47 3 * * *', $$
  delete from private.calls where created_at < now() - interval '180 days';
  delete from cron.job_run_details where end_time < now() - interval '1 day';
$$);
