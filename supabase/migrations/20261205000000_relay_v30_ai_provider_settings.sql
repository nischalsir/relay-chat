-- Relay AI provider settings. The owner pastes the provider key in the app (Relay admin → AI); it is kept in
-- Supabase Vault (encrypted), never in the repo. Model and base URL default to NVIDIA's OpenAI-compatible API.

create table if not exists private.relay_ai_settings (
  id boolean primary key default true check (id),
  model text not null default 'nvidia/nemotron-3.5-bolt-e4b',
  base_url text not null default 'https://integrate.api.nvidia.com/v1',
  key_hint text,
  updated_by uuid,
  updated_at timestamptz not null default now()
);
alter table private.relay_ai_settings enable row level security;
insert into private.relay_ai_settings default values on conflict (id) do nothing;

-- What admins see: whether a key is set (only its last 4 characters), the model and the URL.
create or replace function private.relay_admin_ai_status()
 returns jsonb
 language plpgsql
 stable
 security definer
 set search_path to ''
as $function$
begin
  perform private.require_relay_admin(false);
  return (
    select jsonb_build_object(
      'key_set', exists (select 1 from vault.secrets v where v.name = 'relay_ai_key'),
      'key_hint', s.key_hint,
      'model', s.model,
      'base_url', s.base_url,
      'updated_at', s.updated_at
    ) from private.relay_ai_settings s
  );
end $function$;

-- Owner only. An empty key keeps the current one, so the model can change on its own.
create or replace function private.relay_admin_set_ai(p_key text, p_model text, p_base_url text)
 returns jsonb
 language plpgsql
 security definer
 set search_path to ''
as $function$
declare
  uid uuid := private.require_relay_admin(true);
  k text := nullif(btrim(coalesce(p_key, '')), '');
  m text := nullif(btrim(coalesce(p_model, '')), '');
  u text := nullif(rtrim(btrim(coalesce(p_base_url, '')), '/'), '');
  sid uuid;
begin
  if u is not null and u !~ '^https://[^\s/]+' then raise exception 'invalid_url'; end if;
  if m is not null and length(m) > 120 then raise exception 'invalid_model'; end if;
  if k is not null then
    if length(k) < 16 or length(k) > 400 or k ~ '\s' then raise exception 'invalid_key'; end if;
    select v.id into sid from vault.secrets v where v.name = 'relay_ai_key';
    if sid is null then
      perform vault.create_secret(k, 'relay_ai_key', 'Relay AI provider key');
    else
      perform vault.update_secret(sid, k);
    end if;
  end if;
  update private.relay_ai_settings s set
    model = coalesce(m, s.model),
    base_url = coalesce(u, s.base_url),
    key_hint = case when k is null then s.key_hint else '…' || right(k, 4) end,
    updated_by = uid,
    updated_at = now();
  return private.relay_admin_ai_status();
end $function$;

create or replace function public.relay_admin_ai_status()
 returns jsonb
 language sql
 set search_path to ''
as $function$ select private.relay_admin_ai_status() $function$;

create or replace function public.relay_admin_set_ai(p_key text default null, p_model text default null, p_base_url text default null)
 returns jsonb
 language sql
 set search_path to ''
as $function$ select private.relay_admin_set_ai(p_key, p_model, p_base_url) $function$;

-- Read by the relay-ai edge function only (service role).
create or replace function public.relay_ai_config()
 returns jsonb
 language sql
 stable
 security definer
 set search_path to ''
as $function$
  select jsonb_build_object(
    'key', (select d.decrypted_secret from vault.decrypted_secrets d where d.name = 'relay_ai_key' limit 1),
    'model', s.model,
    'base_url', s.base_url
  ) from private.relay_ai_settings s
$function$;

revoke all on function private.relay_admin_ai_status() from public, anon;
revoke all on function private.relay_admin_set_ai(text, text, text) from public, anon;
revoke all on function public.relay_admin_ai_status() from public, anon;
revoke all on function public.relay_admin_set_ai(text, text, text) from public, anon;
grant execute on function private.relay_admin_ai_status() to authenticated;
grant execute on function private.relay_admin_set_ai(text, text, text) to authenticated;
grant execute on function public.relay_admin_ai_status() to authenticated;
grant execute on function public.relay_admin_set_ai(text, text, text) to authenticated;
revoke all on function public.relay_ai_config() from public, anon, authenticated;
grant execute on function public.relay_ai_config() to service_role;
