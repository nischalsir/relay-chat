-- Relay v46: persist full-song start offset (up to 30m) AND exact clip duration (5s-30s) on Notes
-- so Notes music trimming matches Stories end-to-end.

alter table private.status_notes
  add column if not exists song_clip_duration_ms integer not null default 30000;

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
begin
  perform private.set_status_note_v5(
    note, note_audience, s_title, s_artist, s_artwork, s_preview_url,
    s_start_ms, 30000, g_url, g_width, g_height
  );
end $function$;

create or replace function private.set_status_note_v5(
  note text default '',
  note_audience text default 'friends',
  s_title text default null,
  s_artist text default null,
  s_artwork text default null,
  s_preview_url text default null,
  s_start_ms integer default 0,
  s_clip_duration_ms integer default 30000,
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
  safe_clip int := greatest(5000, least(coalesce(s_clip_duration_ms, 30000), 30000));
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
    user_id, text, audience, song_title, song_artist, song_artwork, song_preview_url,
    song_start_ms, song_clip_duration_ms,
    gif_url, gif_width, gif_height, expires_at, updated_at
  )
  values (
    uid, stored_text, aud, clean_title, left(coalesce(clean_artist, ''), 120), left(coalesce(clean_art, ''), 500),
    left(clean_url, 500),
    case when clean_title is null then 0 else safe_start end,
    case when clean_title is null then 30000 else safe_clip end,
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
        song_clip_duration_ms = excluded.song_clip_duration_ms,
        gif_url = excluded.gif_url,
        gif_width = excluded.gif_width,
        gif_height = excluded.gif_height,
        expires_at = excluded.expires_at,
        updated_at = excluded.updated_at;
end $function$;

create or replace function private.get_status_notes_v5()
returns table(
  user_id uuid, text text, audience text,
  song_title text, song_artist text, song_artwork text, song_preview_url text,
  song_start_ms integer, song_clip_duration_ms integer,
  gif_url text, gif_width integer, gif_height integer,
  expires_at timestamptz, updated_at timestamptz
)
language plpgsql
stable
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
begin
  return query
    select
      n.user_id, n.text, n.audience,
      n.song_title, n.song_artist, n.song_artwork, n.song_preview_url,
      n.song_start_ms, n.song_clip_duration_ms,
      n.gif_url, n.gif_width, n.gif_height,
      n.expires_at, n.updated_at
    from private.status_notes n
    where n.expires_at > now()
      and (
        n.user_id = uid
        or (
          exists (
            select 1 from private.friends f
            where (f.a = uid and f.b = n.user_id) or (f.b = uid and f.a = n.user_id)
          )
          and not private.is_blocked_between(uid, n.user_id)
          and (
            n.audience = 'friends'
            or exists (
              select 1 from private.close_friends cf
              where cf.user_id = n.user_id and cf.friend_id = uid
            )
          )
        )
      )
    order by (n.user_id = uid) desc, n.updated_at desc;
end $function$;

create or replace function public.set_status_note_v5(
  note text default '',
  audience text default 'friends',
  song_title text default null,
  song_artist text default null,
  song_artwork text default null,
  song_preview_url text default null,
  song_start_ms integer default 0,
  song_clip_duration_ms integer default 30000,
  gif_url text default null,
  gif_width integer default null,
  gif_height integer default null
)
returns void
language sql
set search_path to ''
as $function$ select private.set_status_note_v5($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11) $function$;

create or replace function public.get_status_notes_v5()
returns table(
  user_id uuid, text text, audience text,
  song_title text, song_artist text, song_artwork text, song_preview_url text,
  song_start_ms integer, song_clip_duration_ms integer,
  gif_url text, gif_width integer, gif_height integer,
  expires_at timestamptz, updated_at timestamptz
)
language sql
stable
set search_path to ''
as $function$ select * from private.get_status_notes_v5() $function$;

revoke all on function private.set_status_note_v5(text, text, text, text, text, text, integer, integer, text, integer, integer) from public, anon;
revoke all on function private.get_status_notes_v5() from public, anon;
revoke all on function public.set_status_note_v5(text, text, text, text, text, text, integer, integer, text, integer, integer) from public, anon;
revoke all on function public.get_status_notes_v5() from public, anon;
grant execute on function private.set_status_note_v5(text, text, text, text, text, text, integer, integer, text, integer, integer) to authenticated;
grant execute on function private.get_status_notes_v5() to authenticated;
grant execute on function public.set_status_note_v5(text, text, text, text, text, text, integer, integer, text, integer, integer) to authenticated, service_role;
grant execute on function public.get_status_notes_v5() to authenticated, service_role;
