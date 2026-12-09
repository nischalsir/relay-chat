-- Relay v52: fix Postgres regex repetition limit (DUPMAX = 255) in private.set_profile_song.
-- Previously '^https://\S{3,1000}$' threw 2201B "invalid regular expression: invalid repetition count(s)".
create or replace function private.set_profile_song(song jsonb) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if song is not null and (
      jsonb_typeof(song) <> 'object'
      or char_length(coalesce(song ->> 'title', '')) not between 1 and 120
      or char_length(coalesce(song ->> 'artist', '')) > 120
      or char_length(coalesce(song ->> 'preview', '')) not between 11 and 1008
      or coalesce(song ->> 'preview', '') !~ '^https://\S+$'
      or (song ->> 'artwork' is not null and (
          char_length(song ->> 'artwork') not between 11 and 1008
          or song ->> 'artwork' !~ '^https://\S+$'))
      or coalesce(song ->> 'start', '0') !~ '^[0-9]{1,8}$'
      or coalesce(song ->> 'clip', '15000') !~ '^[0-9]{4,5}$') then
    raise exception 'invalid_input';
  end if;
  update public.profiles p set profile_song = case when song is null then null else jsonb_build_object(
      'title', song ->> 'title',
      'artist', coalesce(song ->> 'artist', ''),
      'artwork', song ->> 'artwork',
      'preview', song ->> 'preview',
      'start', coalesce((song ->> 'start')::int, 0),
      'clip', least(greatest(coalesce((song ->> 'clip')::int, 15000), 5000), 30000)) end,
    updated_at = now()
  where p.id = uid;
end $$;

revoke all on function private.set_profile_song(jsonb) from public, anon, authenticated;
grant execute on function private.set_profile_song(jsonb) to authenticated;
