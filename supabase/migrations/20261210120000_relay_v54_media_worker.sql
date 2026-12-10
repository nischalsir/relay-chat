-- relay_v54: the relay-media Cloudflare Worker (cloudflare/relay-media/worker.js).
--
-- Files go to and from R2 through the Worker in one request each, as the signed-in user; the database still decides
-- with allow_upload and allow_download. Only the Worker knows a file really arrived and how big it is, so it confirms
-- the upload with a proof made from a key it shares with this database (vault secret relay_worker_key).
--
-- Notifications: a push just queued is taken straight away and handed to the Worker (vault secret push_worker_url),
-- signed with the same key. The Worker sends it to Firebase and finishes it with another proof. Anything it can't
-- finish is retried by the sweep through the push-dispatch function, as before. Without push_worker_url, nothing
-- changes.

create or replace function private.worker_key() returns text
language sql stable security definer set search_path = '' as $$
  select s.decrypted_secret from vault.decrypted_secrets s where s.name = 'relay_worker_key'
$$;

-- Whether proof is the Worker's signature of words.
create or replace function private.worker_signed(words text, proof text) returns boolean
language sql stable security definer set search_path = '' as $$
  select k is not null and proof is not null and words is not null
    and encode(extensions.hmac(words, k, 'sha256'), 'hex') = lower(proof)
  from (select private.worker_key() as k) key
$$;

-- The Worker put the file in R2 for this user, and it is this big.
create or replace function private.media_upload_finished(path text, size bigint, proof text) returns boolean
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if not private.worker_signed(path || ':' || size::text, proof) then raise exception 'not_allowed'; end if;
  if not exists (select 1 from private.uploads u where u.path = media_upload_finished.path and u.user_id = uid) then
    raise exception 'not_found';
  end if;
  return private.upload_done(path, size);
end $$;

create or replace function public.media_upload_finished(path text, size bigint, proof text) returns boolean
language sql security invoker set search_path = '' as $$ select private.media_upload_finished($1, $2, $3) $$;

-- The Worker sent a push (and these devices are gone for good).
create or replace function private.worker_finish_push(push_id bigint, gone_fids text[], proof text) returns void
language plpgsql security definer set search_path = '' as $$
begin
  if not private.worker_signed(push_id::text || ':' || array_to_string(coalesce(gone_fids, '{}'), ','), proof) then
    raise exception 'not_allowed';
  end if;
  perform private.finish_push(push_id, gone_fids);
end $$;

-- Definer: the Worker calls it as anon, which may not use the private schema.
create or replace function public.worker_finish_push(push_id bigint, gone_fids text[], proof text) returns void
language sql security definer set search_path = '' as $$ select private.worker_finish_push($1, $2, $3) $$;

-- Hands the pushes that are due to the Worker, or, without one, pokes push-dispatch as before.
create or replace function private.poke_worker() returns void
language plpgsql security definer set search_path = '' as $$
declare
  url text := (select s.decrypted_secret from vault.decrypted_secrets s where s.name = 'push_worker_url');
  k text := private.worker_key();
  batch jsonb;
begin
  if url is null or k is null then
    perform private.poke_dispatch();
    return;
  end if;
  select jsonb_build_object('at', extract(epoch from now())::bigint, 'pushes', coalesce(jsonb_agg(to_jsonb(c)), '[]'::jsonb))
    into batch from private.claim_pushes(50) c;
  if jsonb_array_length(batch -> 'pushes') = 0 then return; end if;
  -- pg_net sends the body as body::text, which is what is signed.
  perform net.http_post(url := url, body := batch,
    headers := jsonb_build_object('content-type', 'application/json',
      'x-relay-sig', encode(extensions.hmac(batch::text, k, 'sha256'), 'hex')));
end $$;

create or replace function private.poke_after_queue() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  perform private.poke_worker();
  return null;
exception when others then
  -- The sweep will send it. A notification problem must never stop a message.
  return null;
end $$;

revoke execute on function
  private.worker_key(), private.worker_signed(text, text), private.media_upload_finished(text, bigint, text),
  public.media_upload_finished(text, bigint, text), private.worker_finish_push(bigint, text[], text),
  public.worker_finish_push(bigint, text[], text), private.poke_worker()
from public, anon, authenticated;
grant execute on function private.media_upload_finished(text, bigint, text), public.media_upload_finished(text, bigint, text)
  to authenticated;
-- The Worker finishes pushes with the publishable key only; the proof is what counts.
grant execute on function public.worker_finish_push(bigint, text[], text) to anon, authenticated;

-- The shared key, made here once. The Worker's WORKER_KEY secret is set to the same value.
do $$
begin
  if not exists (select 1 from vault.secrets where name = 'relay_worker_key') then
    perform vault.create_secret(encode(extensions.gen_random_bytes(32), 'hex'), 'relay_worker_key');
  end if;
end $$;
