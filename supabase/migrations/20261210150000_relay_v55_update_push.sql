-- A new GitHub release is announced as a push notification on every signed-in phone, which opens the app's
-- Updates page, instead of a message in the Relay chat.

alter table private.push_outbox drop constraint push_outbox_kind_check;
alter table private.push_outbox add constraint push_outbox_kind_check
  check (kind in ('message', 'unsent', 'read', 'call', 'call_over', 'friend', 'update'));

create or replace function private.relay_release_announce(release jsonb) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  rel bigint := (release ->> 'id')::bigint;
  first_one boolean := not exists (select 1 from private.relay_releases);
  notes text := btrim(regexp_replace(coalesce(release ->> 'body', ''), E'\\r', '', 'g'));
  tag text := release ->> 'tag_name';
  sent int;
begin
  if rel is null or release ->> 'html_url' !~ '^https://github\.com/' or coalesce((release ->> 'draft')::boolean, false)
      or coalesce((release ->> 'prerelease')::boolean, false) or tag !~ '^v?[0-9]+(\.[0-9]+){0,3}$' then
    return null;
  end if;
  insert into private.relay_releases (release_id, tag, url, published_at)
    values (rel, tag, release ->> 'html_url', (release ->> 'published_at')::timestamptz)
    on conflict (release_id) do nothing;
  if not found or first_one then return null; end if;
  -- Only the first lines of the notes, and never the APK file names.
  notes := left(regexp_replace(notes, E'\\n*Install Relay-[^\\n]*', '', 'g'), 600);
  insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
    select distinct 'update', d.user_id, jsonb_build_object(
        'version', tag,
        'title', E'\U0001F680 New Relay update: ' || left(coalesce(nullif(release ->> 'name', ''), tag), 80),
        'notes', notes),
      'update:' || tag || ':' || d.user_id
    from private.devices d
    -- Someone who turned off update alerts for Relay gets none.
    where not exists (select 1 from private.relay_prefs p where p.user_id = d.user_id and not p.updates)
    on conflict (dedupe_key) do nothing;
  get diagnostics sent = row_count;
  perform private.relay_log(null, 'release_announced', null, null, jsonb_build_object('tag', tag, 'pushes', sent));
  return null;
end $$;
