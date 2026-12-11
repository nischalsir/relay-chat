-- Relay v64: get_referral_stats_v2 returns invited_count, referred_by, can_claim (<7d unclaimed), and stars_earned.

create or replace function private.get_referral_stats_v2()
returns table (invited_count bigint, referred_by text, can_claim boolean, stars_earned bigint)
language plpgsql
stable
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  ref_rows bigint;
  tx_rows bigint;
  ref_user text;
  already_claimed boolean;
  within_window boolean;
  earned bigint;
begin
  select count(*)::bigint into ref_rows
    from private.referrals r
   where r.referrer_id = uid;

  select count(*)::bigint, coalesce(sum(t.delta), 0)::bigint
    into tx_rows, earned
    from private.star_transactions t
   where t.user_id = uid
     and t.kind = 'referral_bonus'
     and t.note like '% joined via your invite';

  select p.username into ref_user
    from private.referrals r
    join public.profiles p on p.id = r.referrer_id
   where r.referred_id = uid
   limit 1;

  already_claimed := exists (select 1 from private.referrals r where r.referred_id = uid)
    or exists (
      select 1 from private.star_transactions t
       where t.user_id = uid
         and t.kind = 'referral_bonus'
         and t.note like 'Joined via %'
    );

  within_window := exists (
    select 1 from public.profiles p
     where p.id = uid
       and p.created_at >= now() - interval '7 days'
  );

  return query
    select
      greatest(coalesce(ref_rows, 0), coalesce(tx_rows, 0))::bigint,
      ref_user,
      (not already_claimed and within_window),
      coalesce(earned, 0)::bigint;
end $function$;

create or replace function public.get_referral_stats_v2()
returns table (invited_count bigint, referred_by text, can_claim boolean, stars_earned bigint)
language sql
stable
security invoker
set search_path to ''
as $function$ select * from private.get_referral_stats_v2() $function$;

revoke all on function private.get_referral_stats_v2() from public, anon;
revoke all on function public.get_referral_stats_v2() from public, anon;
grant execute on function private.get_referral_stats_v2() to authenticated;
grant execute on function public.get_referral_stats_v2() to authenticated;
