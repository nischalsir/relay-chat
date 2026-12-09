-- Relay v41: relay_info also says which plan the person's active badge came from ("planMonths": 1, 3 or 12),
-- so the Verified page can mark the current plan and offer the others. Null when the badge is a free trial
-- or was granted without a paid plan. Older apps ignore the new field.

create or replace function private.relay_info()
 returns jsonb
 language plpgsql
 stable security definer
 set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  v private.relay_verifications;
  prof public.profiles;
  active boolean;
  s jsonb;
begin
  select x.* into v from private.relay_verifications x where x.user_id = uid order by x.created_at desc limit 1;
  select p.* into prof from public.profiles p where p.id = uid;
  select st.data into s from private.relay_settings st limit 1;
  active := prof.id is not null and prof.verified_at is not null
    and (prof.verified_until is null or prof.verified_until > now());
  return jsonb_build_object(
    'relay', private.relay_id(),
    'conversation', (select t.conversation_id from private.relay_threads t where t.user_id = uid),
    'verified', active,
    'verifiedAt', case when active then prof.verified_at else null end,
    'verifiedUntil', case when active then prof.verified_until else null end,
    'planMonths', case when active then (
        select x.plan_months from private.relay_verifications x
        where x.user_id = uid and x.status = 'approved'
        order by coalesce(x.decided_at, x.created_at) desc limit 1
      ) else null end,
    'trialEligible', (prof.id is not null and not prof.verification_trial_used and not active),
    'trialUsed', coalesce(prof.verification_trial_used, false),
    'fee', s -> 'fee',
    'currency', coalesce(s ->> 'currency', 'NPR'),
    'admin', private.is_relay_admin(uid),
    'verificationOpen', private.verification_open(),
    'request', case when v.id is null then null else jsonb_build_object('id', v.id, 'status', v.status, 'reason', v.reason) end,
    'pinned', (select d.message_id from private.relay_deliveries d join private.relay_announcements a on a.id = d.announcement_id
               where d.user_id = uid and a.pinned and a.status = 'sent' order by a.sent_at desc limit 1),
    'prefs', coalesce((select jsonb_build_object('announcements', p.announcements, 'updates', p.updates)
                       from private.relay_prefs p where p.user_id = uid), '{"announcements":true,"updates":true}'));
end $function$;
