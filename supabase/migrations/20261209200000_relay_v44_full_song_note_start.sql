-- Relay v44: raise song_start_ms cap from 30s (30,000 ms) to 30 minutes (1,800,000 ms)
-- in both set_status_note_v4 (with GIF notes from v43) and set_status_note_v3 so Notes can
-- select any clip inside a full-length song.

create or replace function private.set_status_note_v4(
  note text default '',
  note_audience text default 'friends',
  s_title text default null,
  s_artist text default null,
  s_artwork text default null,
  s_preview_url text default null,
  s_start_ms integer default 0,
  g_url text default null,
  g_width integer default null,
  g_height integer default null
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
  safe_start int := greatest(0, least(coalesce(s_start_ms, 0), 1800000));
  clean_gif text := nullif(btrim(coalesce(g_url, '')), '');
  max_note int := case when private.is_verified_active(uid) then 120 else 60 end;
  stored_text text;
begin
  if clean = '' and clean_title is null and clean_gif is null then
    perform private.set_status_note('');
    return;
  end if;
  if char_length(clean) > max_note then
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
  if clean_gif is not null and (
    left(clean_gif, 25) <> 'https://static.klipy.com/'
    or char_length(clean_gif) > 500
    or coalesce(g_width, 0) not between 1 and 4000
    or coalesce(g_height, 0) not between 1 and 4000
  ) then
    raise exception 'invalid_gif';
  end if;
  stored_text := case
    when clean <> '' then clean
    when clean_title is not null then left('🎵 ' || clean_title, max_note)
    else 'GIF'
  end;
  perform private.check_rate(uid, 'status_note', 20, interval '1 hour');
  insert into private.status_notes (
    user_id, text, audience, song_title, song_artist, song_artwork, song_preview_url, song_start_ms,
    gif_url, gif_width, gif_height, expires_at, updated_at
  )
  values (
    uid, stored_text, aud, clean_title, left(coalesce(clean_artist, ''), 120), left(coalesce(clean_art, ''), 500),
    left(clean_url, 500), safe_start,
    clean_gif, case when clean_gif is null then null else g_width end, case when clean_gif is null then null else g_height end,
    now() + interval '24 hours', now()
  )
  on conflict (user_id) do update
    set text = excluded.text,
        audience = excluded.audience,
        song_title = excluded.song_title,
        song_artist = excluded.song_artist,
        song_artwork = excluded.song_artwork,
        song_preview_url = excluded.song_preview_url,
        song_start_ms = excluded.song_start_ms,
        gif_url = excluded.gif_url,
        gif_width = excluded.gif_width,
        gif_height = excluded.gif_height,
        expires_at = excluded.expires_at,
        updated_at = excluded.updated_at;
end $function$;

create or replace function private.set_status_note_v3(
  note text default ''::text,
  note_audience text default 'friends'::text,
  s_title text default null::text,
  s_artist text default null::text,
  s_artwork text default null::text,
  s_preview_url text default null::text,
  s_start_ms integer default 0
) returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  uid uuid := private.require_user();
  clean text := btrim(coalesce(note, ''));
  aud text := case when note_audience = 'close_friends' then 'close_friends' else 'friends' end;
  clean_title text := nullif(btrim(coalesce(s_title, '')), '');
  clean_artist text := nullif(btrim(coalesce(s_artist, '')), '');
  clean_art text := nullif(btrim(coalesce(s_artwork, '')), '');
  clean_url text := nullif(btrim(coalesce(s_preview_url, '')), '');
  safe_start int := greatest(0, least(coalesce(s_start_ms, 0), 1800000));
  max_note int := case when private.is_verified_active(uid) then 120 else 60 end;
  stored_text text;
begin
  if clean = '' and clean_title is null then
    perform private.set_status_note('');
    return;
  end if;
  if char_length(clean) > max_note then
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
  stored_text := case when clean <> '' then clean else left('🎵 ' || clean_title, max_note) end;
  perform private.check_rate(uid, 'status_note', 20, interval '1 hour');
  insert into private.status_notes (
    user_id, text, audience, song_title, song_artist, song_artwork, song_preview_url, song_start_ms, expires_at, updated_at
  )
  values (
    uid,
    stored_text,
    aud,
    clean_title,
    left(coalesce(clean_artist, ''), 120),
    left(coalesce(clean_art, ''), 500),
    left(clean_url, 500),
    safe_start,
    now() + interval '24 hours',
    now()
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
end $$;

revoke all on function private.set_status_note_v4(text, text, text, text, text, text, integer, text, integer, integer) from public, anon;
grant execute on function private.set_status_note_v4(text, text, text, text, text, text, integer, text, integer, integer) to authenticated;
grant execute on function private.set_status_note_v3(text, text, text, text, text, text, integer) to authenticated;
