-- Relay v100: Relay only tells people to watch ads while ads are switched on. Until then it says they aren't available
-- yet and points to inviting a friend. The words change by themselves when an admin turns ads on or off.

create function private.ads_give_verified() returns boolean
language sql stable security definer set search_path = '' as $$
  select coalesce((select s.ads_enabled and s.rewarded_verified_enabled from private.ad_settings s where s.id = 1), false)
$$;
revoke execute on function private.ads_give_verified() from public, anon, authenticated;

create or replace function private.verified_how() returns text
language sql stable security definer set search_path = '' as $$
  select case when private.ads_give_verified() then
    E'Relay Verified is free:\n'
      || E'• Watch short ads in Settings → Free Verified. The page shows how many are left and how many days you get.\n'
      || '• Invite a friend: you both get ' || private.invite_reward_days() || E' days.\n\n'
  else
    'Relay Verified is free. Invite a friend: when they join with your link, you both get ' || private.invite_reward_days()
      || E' days.\n\nGetting it by watching ads isn''t available yet. Settings → Free Verified will show when it is.\n\n'
  end || 'Days add up. If you don''t see Free Verified in Settings, update Relay first.'
$$;
revoke execute on function private.verified_how() from public, anon, authenticated;

do $$
declare
  def text := pg_get_functiondef('public.relay_ai_facts(uuid)'::regprocedure);
  mark text := '    ''inviteRewardDays'', private.invite_reward_days(),';
begin
  if position(mark in def) = 0 then raise exception 'relay_ai_facts is not what v100 expects'; end if;
  execute replace(def, mark, mark || E'\n    ''adsOpen'', private.ads_give_verified(),');
end $$;

update private.relay_faq set answer = 'Relay Verified is free. Invite a friend from Settings → Invite friends: when they join, you both get 3 days. '
  'Settings → Free Verified also gives days for watching short ads, when ads are available; the page says if they are. Days add up.'
  where question = 'How do I verify my account?';
