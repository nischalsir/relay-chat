-- Relay v59: liking a friend's note is a like, not a reply.
--
-- A like belongs to one version of a note (its updated_at), so posting a new note starts with no likes. Only someone
-- who can see the note may like it, and nobody likes their own. get_status_notes_v6 is v5 plus, per note, whether I
-- liked it, how many like it, and (on my own note only) who.

create table if not exists private.note_likes (
  owner_id uuid not null references public.profiles(id) on delete cascade,
  liker_id uuid not null references public.profiles(id) on delete cascade,
  note_at timestamptz not null,
  created_at timestamptz not null default now(),
  primary key (owner_id, liker_id),
  check (owner_id <> liker_id)
);
alter table private.note_likes enable row level security;

create or replace function private.set_note_like(owner uuid, liked boolean)
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  current_at timestamptz;
begin
  if owner = uid then raise exception 'invalid_input'; end if;
  -- The note must be one I can see right now.
  select n.updated_at into current_at
    from private.get_status_notes_v5() n
    where n.user_id = owner;
  if current_at is null then raise exception 'not_found'; end if;
  if coalesce(liked, false) then
    perform private.check_rate(uid, 'note_like', 120, interval '1 hour');
    insert into private.note_likes (owner_id, liker_id, note_at)
      values (owner, uid, current_at)
      on conflict (owner_id, liker_id) do update set note_at = excluded.note_at, created_at = now();
  else
    delete from private.note_likes l where l.owner_id = owner and l.liker_id = uid;
  end if;
end $function$;

create or replace function public.set_note_like(owner uuid, liked boolean)
returns void
language sql
set search_path to ''
as $function$ select private.set_note_like(owner, liked) $function$;

create or replace function private.get_status_notes_v6()
returns table(
  user_id uuid, text text, audience text,
  song_title text, song_artist text, song_artwork text, song_preview_url text,
  song_start_ms integer, song_clip_duration_ms integer,
  gif_url text, gif_width integer, gif_height integer,
  expires_at timestamptz, updated_at timestamptz,
  liked_by_me boolean, like_count integer, likers uuid[]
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
      n.expires_at, n.updated_at,
      exists (
        select 1 from private.note_likes l
        where l.owner_id = n.user_id and l.liker_id = uid and l.note_at = n.updated_at
      ),
      (select count(*)::int from private.note_likes l where l.owner_id = n.user_id and l.note_at = n.updated_at),
      case when n.user_id = uid then (
        select coalesce(array_agg(l.liker_id order by l.created_at desc), '{}')
        from private.note_likes l
        where l.owner_id = n.user_id and l.note_at = n.updated_at
          and not private.is_blocked_between(uid, l.liker_id)
      ) else '{}'::uuid[] end
    from private.get_status_notes_v5() n;
end $function$;

create or replace function public.get_status_notes_v6()
returns table(
  user_id uuid, text text, audience text,
  song_title text, song_artist text, song_artwork text, song_preview_url text,
  song_start_ms integer, song_clip_duration_ms integer,
  gif_url text, gif_width integer, gif_height integer,
  expires_at timestamptz, updated_at timestamptz,
  liked_by_me boolean, like_count integer, likers uuid[]
)
language sql
stable
set search_path to ''
as $function$ select * from private.get_status_notes_v6() $function$;

revoke all on function private.set_note_like(uuid, boolean) from public, anon;
revoke all on function public.set_note_like(uuid, boolean) from public, anon;
revoke all on function private.get_status_notes_v6() from public, anon;
revoke all on function public.get_status_notes_v6() from public, anon;
grant execute on function private.set_note_like(uuid, boolean) to authenticated;
grant execute on function public.set_note_like(uuid, boolean) to authenticated, service_role;
grant execute on function private.get_status_notes_v6() to authenticated;
grant execute on function public.get_status_notes_v6() to authenticated, service_role;
