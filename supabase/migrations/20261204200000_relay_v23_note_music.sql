-- Add Instagram-style Music metadata columns to 24h Status Notes
alter table private.status_notes
  add column if not exists song_title text,
  add column if not exists song_artist text,
  add column if not exists song_artwork text,
  add column if not exists song_preview_url text,
  add column if not exists song_start_ms int not null default 0;

create or replace function private.set_status_note_v3(
  note text default '',
  note_audience text default 'friends',
  s_title text default null,
  s_artist text default null,
  s_artwork text default null,
  s_preview_url text default null,
  s_start_ms int default 0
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
  safe_start int := greatest(0, least(coalesce(s_start_ms, 0), 30000));
  stored_text text;
begin
  if clean = '' and clean_title is null then
    perform private.set_status_note('');
    return;
  end if;
  if char_length(clean) > 60 then
    raise exception 'invalid_text';
  end if;
  if clean_title is not null and (char_length(clean_title) > 120 or clean_url is null or left(clean_url, 8) <> 'https://') then
    raise exception 'invalid_text';
  end if;
  stored_text := case when clean <> '' then clean else left('🎵 ' || clean_title, 60) end;
  perform private.check_rate(uid, 'status_note', 20, interval '1 hour');
  insert into private.status_notes (
    user_id, text, audience, song_title, song_artist, song_artwork, song_preview_url, song_start_ms, expires_at, updated_at
  )
  values (
    uid, stored_text, aud, clean_title, left(coalesce(clean_artist, ''), 120), left(coalesce(clean_art, ''), 500), left(clean_url, 500), safe_start, now() + interval '24 hours', now()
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
end $function$;

create or replace function public.set_status_note_v3(
  note text default '',
  audience text default 'friends',
  song_title text default null,
  song_artist text default null,
  song_artwork text default null,
  song_preview_url text default null,
  song_start_ms int default 0
)
returns void
language sql
set search_path to ''
as $function$ select private.set_status_note_v3($1, $2, $3, $4, $5, $6, $7) $function$;

create or replace function private.get_status_notes_v3()
returns table (
  user_id uuid,
  text text,
  audience text,
  song_title text,
  song_artist text,
  song_artwork text,
  song_preview_url text,
  song_start_ms int,
  expires_at timestamptz,
  updated_at timestamptz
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
      n.song_title, n.song_artist, n.song_artwork, n.song_preview_url, n.song_start_ms,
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

create or replace function public.get_status_notes_v3()
returns table (
  user_id uuid,
  text text,
  audience text,
  song_title text,
  song_artist text,
  song_artwork text,
  song_preview_url text,
  song_start_ms int,
  expires_at timestamptz,
  updated_at timestamptz
)
language sql
stable
set search_path to ''
as $function$ select * from private.get_status_notes_v3() $function$;

grant execute on function private.set_status_note_v3(text, text, text, text, text, text, int) to authenticated;
grant execute on function public.set_status_note_v3(text, text, text, text, text, text, int) to authenticated;
grant execute on function private.get_status_notes_v3() to authenticated;
grant execute on function public.get_status_notes_v3() to authenticated;
