-- Companion destructive-DDL migration for Relay v25 (run once in Supabase SQL Editor or `supabase db push`):
-- 1) Relaxes bio limit to 300 chars and status note limit to 120 chars (RPCs enforce 160/60 for free, 300/120 for Verified).
-- 2) Backfills existing non-official verified accounts with a 1-month verified_until timestamp.

alter table public.profiles drop constraint if exists profiles_bio_check;
alter table public.profiles add constraint profiles_bio_check check (char_length(bio) <= 300);

alter table private.status_notes drop constraint if exists status_notes_text_check;
alter table private.status_notes add constraint status_notes_text_check check (char_length(text) between 1 and 120);

do $$
begin
  perform set_config('relay.badge', 'on', true);
  update public.profiles
     set verified_until = now() + interval '1 month',
         verification_trial_used = true
   where verified_at is not null
     and verified_until is null
     and not official;
  perform set_config('relay.badge', 'off', true);
end $$;
