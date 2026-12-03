-- Encrypted chat backups, messages only, in Cloudflare R2.
--
-- The phone encrypts the backup with a random key of its own (D) before upload. D is stored here only wrapped, under
-- a key made from the person's 6-digit PIN and a random 32-byte share kept in this table. The share is given back only
-- for the right PIN, and 10 wrong PINs in a row delete the backup. So a copy of the backup file, or of the file and
-- the wrapped key, is useless on its own. Whoever can read this table directly could still try all million PINs:
-- the owner chose a PIN over a long password knowing that (2026-12-03), and the privacy page says so.

create table private.backups (
  user_id uuid primary key references auth.users (id) on delete cascade,
  salt bytea not null check (octet_length(salt) = 16),
  -- bcrypt of the PIN proof (hex). The proof is made from the PIN on the phone; the PIN itself never arrives.
  proof_hash text not null,
  server_share bytea not null check (octet_length(server_share) = 32),
  -- D, encrypted: nonce, key and tag.
  wrapped_key bytea not null check (octet_length(wrapped_key) between 44 and 128),
  tries int not null default 0,
  -- The backup file in R2, once one has been made.
  path text,
  size bigint,
  made_at timestamptz,
  -- An upload not confirmed yet.
  pending_path text,
  pin_set_at timestamptz not null default now()
);
alter table private.backups enable row level security;

create function private.backup_max_tries() returns int language sql immutable set search_path = '' as $$ select 10 $$;
create function private.backup_max_size() returns bigint language sql immutable set search_path = '' as $$ select 104857600::bigint $$;

-- Whatever leaves this table leaves R2 too.
create function private.drop_backup_files() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  insert into private.file_deletions (path, store)
    select p, 'r2' from unnest(array[old.path, old.pending_path]) p where p is not null
    on conflict do nothing;
  return null;
end $$;
create trigger drop_backup_files after delete on private.backups
  for each row execute function private.drop_backup_files();

-- A new PIN. With keep, the same key D is wrapped again (changing the PIN on the phone that makes the backups) and
-- the file stays. Without it, the old file goes: it was made with a key this phone does not have.
create function private.backup_set_pin(salt bytea, proof bytea, server_share bytea, wrapped_key bytea, keep boolean) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  old private.backups;
begin
  if octet_length(salt) is distinct from 16 or octet_length(proof) is distinct from 32
    or octet_length(server_share) is distinct from 32 or octet_length(wrapped_key) not between 44 and 128 then
    raise exception 'invalid_backup';
  end if;
  select b.* into old from private.backups b where b.user_id = uid for update;
  if found and not coalesce(keep, false) then
    insert into private.file_deletions (path, store)
      select p, 'r2' from unnest(array[old.path, old.pending_path]) p where p is not null
      on conflict do nothing;
  end if;
  insert into private.backups as b (user_id, salt, proof_hash, server_share, wrapped_key)
    values (uid, backup_set_pin.salt, extensions.crypt(encode(proof, 'hex'), extensions.gen_salt('bf', 8)),
            backup_set_pin.server_share, backup_set_pin.wrapped_key)
    on conflict (user_id) do update set
      salt = excluded.salt, proof_hash = excluded.proof_hash, server_share = excluded.server_share,
      wrapped_key = excluded.wrapped_key, tries = 0, pin_set_at = now(),
      path = case when coalesce(keep, false) then b.path end,
      size = case when coalesce(keep, false) then b.size end,
      made_at = case when coalesce(keep, false) then b.made_at end,
      pending_path = case when coalesce(keep, false) then b.pending_path end;
end $$;

-- What a phone needs to offer a restore: when, how big, how many tries are left, and the salt for the PIN.
create function private.backup_info() returns jsonb
language sql stable security definer set search_path = '' as $$
  select jsonb_build_object(
    'salt', encode(b.salt, 'base64'),
    'made_at', b.made_at,
    'size', b.size,
    'tries_left', private.backup_max_tries() - b.tries)
  from private.backups b where b.user_id = private.require_user()
$$;

-- The share and the wrapped key for the right PIN. A wrong one counts, and is kept counted: this answers instead of
-- raising, so the count is not rolled back.
create function private.backup_unlock(proof bytea) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  saved private.backups;
begin
  select b.* into saved from private.backups b where b.user_id = uid for update;
  if not found then raise exception 'not_found'; end if;
  if proof is not null and octet_length(proof) = 32
    and saved.proof_hash = extensions.crypt(encode(proof, 'hex'), saved.proof_hash) then
    update private.backups b set tries = 0 where b.user_id = uid;
    return jsonb_build_object('ok', true, 'server_share', encode(saved.server_share, 'base64'),
      'wrapped_key', encode(saved.wrapped_key, 'base64'), 'has_file', saved.path is not null);
  end if;
  if saved.tries + 1 >= private.backup_max_tries() then
    delete from private.backups b where b.user_id = uid;
    return jsonb_build_object('ok', false, 'tries_left', 0, 'deleted', true);
  end if;
  update private.backups b set tries = b.tries + 1 where b.user_id = uid;
  return jsonb_build_object('ok', false, 'tries_left', private.backup_max_tries() - saved.tries - 1, 'deleted', false);
end $$;

-- Where the next backup file goes (the chat-backup function signs the upload). An earlier unconfirmed one goes.
create function private.backup_upload(size bigint) returns text
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  saved private.backups;
  new_path text := 'backups/' || uid || '/' || gen_random_uuid();
begin
  if size is null or size < 1 then raise exception 'invalid_backup'; end if;
  if size > private.backup_max_size() then raise exception 'too_large'; end if;
  select b.* into saved from private.backups b where b.user_id = uid for update;
  if not found then raise exception 'not_found'; end if;
  if saved.pending_path is not null then
    insert into private.file_deletions (path, store) values (saved.pending_path, 'r2') on conflict do nothing;
  end if;
  update private.backups b set pending_path = new_path where b.user_id = uid;
  return new_path;
end $$;

-- The upload arrived (the function has seen it in R2): it becomes the backup and the previous file goes.
create function private.backup_saved(uid uuid, path text, size bigint) returns boolean
language plpgsql security definer set search_path = '' as $$
declare
  saved private.backups;
begin
  select b.* into saved from private.backups b where b.user_id = uid for update;
  if not found or saved.pending_path is distinct from backup_saved.path then return false; end if;
  if size is null or size < 1 or size > private.backup_max_size() then
    insert into private.file_deletions (path, store) values (backup_saved.path, 'r2') on conflict do nothing;
    update private.backups b set pending_path = null where b.user_id = uid;
    return false;
  end if;
  if saved.path is not null then
    insert into private.file_deletions (path, store) values (saved.path, 'r2') on conflict do nothing;
  end if;
  update private.backups b set path = backup_saved.path, size = backup_saved.size, made_at = now(), pending_path = null
    where b.user_id = uid;
  return true;
end $$;

-- The backup file, for this person only. It is useless without the share, so no PIN is needed to fetch it.
create function private.backup_file() returns text
language plpgsql stable security definer set search_path = '' as $$
declare
  found_path text;
begin
  select b.path into found_path from private.backups b where b.user_id = private.require_user();
  if found_path is null then raise exception 'not_found'; end if;
  return found_path;
end $$;

-- Backup off: the PIN, the key and the file all go.
create function private.backup_delete() returns void
language sql security definer set search_path = '' as $$
  delete from private.backups b where b.user_id = private.require_user();
$$;

-- Wrappers ---------------------------------------------------------------------------------------------------
create function public.backup_set_pin(salt bytea, proof bytea, server_share bytea, wrapped_key bytea, keep boolean) returns void
language sql security invoker set search_path = '' as $$ select private.backup_set_pin($1, $2, $3, $4, $5) $$;
create function public.backup_info() returns jsonb
language sql security invoker set search_path = '' as $$ select private.backup_info() $$;
create function public.backup_unlock(proof bytea) returns jsonb
language sql security invoker set search_path = '' as $$ select private.backup_unlock($1) $$;
create function public.backup_upload(size bigint) returns text
language sql security invoker set search_path = '' as $$ select private.backup_upload($1) $$;
create function public.backup_saved(uid uuid, path text, size bigint) returns boolean
language sql security invoker set search_path = '' as $$ select private.backup_saved($1, $2, $3) $$;
create function public.backup_file() returns text
language sql security invoker set search_path = '' as $$ select private.backup_file() $$;
create function public.backup_delete() returns void
language sql security invoker set search_path = '' as $$ select private.backup_delete() $$;

-- Grants -----------------------------------------------------------------------------------------------------
revoke execute on function
  private.backup_max_tries(), private.backup_max_size(), private.drop_backup_files(),
  private.backup_set_pin(bytea, bytea, bytea, bytea, boolean), private.backup_info(), private.backup_unlock(bytea),
  private.backup_upload(bigint), private.backup_saved(uuid, text, bigint), private.backup_file(), private.backup_delete(),
  public.backup_set_pin(bytea, bytea, bytea, bytea, boolean), public.backup_info(), public.backup_unlock(bytea),
  public.backup_upload(bigint), public.backup_saved(uuid, text, bigint), public.backup_file(), public.backup_delete()
from public, anon, authenticated;
grant execute on function
  private.backup_max_tries(), private.backup_max_size(),
  private.backup_set_pin(bytea, bytea, bytea, bytea, boolean), private.backup_info(), private.backup_unlock(bytea),
  private.backup_upload(bigint), private.backup_file(), private.backup_delete(),
  public.backup_set_pin(bytea, bytea, bytea, bytea, boolean), public.backup_info(), public.backup_unlock(bytea),
  public.backup_upload(bigint), public.backup_file(), public.backup_delete()
to authenticated;
grant execute on function
  private.backup_max_tries(), private.backup_max_size(),
  private.backup_saved(uuid, text, bigint), public.backup_saved(uuid, text, bigint)
to service_role;
