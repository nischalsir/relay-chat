-- Relay v35: real Relay facts for Relay AI, about the person asking only.
-- Plan prices, the newest Relay version (from the GitHub release check) and the version on the user's phone,
-- and their open verification request. Called by the relay-ai edge function with the service role.

create or replace function public.relay_ai_facts(p_user_id uuid) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  rel private.relay_releases;
  req private.relay_verifications;
  mine text;
begin
  if coalesce(auth.role(), '') <> 'service_role' then
    raise exception 'forbidden';
  end if;

  select r.* into rel from private.relay_releases r order by r.published_at desc nulls last limit 1;
  select d.app_version into mine from private.devices d
    where d.user_id = p_user_id and d.app_version is not null
    order by d.updated_at desc nulls last limit 1;
  select v.* into req from private.relay_verifications v
    where v.user_id = p_user_id and v.status in ('awaiting_payment', 'pending', 'needs_more')
    order by v.created_at desc limit 1;

  return jsonb_build_object(
    'currency', coalesce((select s.data ->> 'currency' from private.relay_settings s limit 1), 'NPR'),
    'paymentMethod', coalesce((select s.data ->> 'payment_method' from private.relay_settings s limit 1), 'eSewa'),
    'plans', jsonb_build_array(
      jsonb_build_object('label', '1 month', 'price', private.relay_plan_fee(1)),
      jsonb_build_object('label', '3 months', 'price', private.relay_plan_fee(3)),
      jsonb_build_object('label', '1 year', 'price', private.relay_plan_fee(12))
    ),
    'latestVersion', ltrim(rel.tag, 'v'),
    'latestUrl', rel.url,
    'latestAt', rel.published_at,
    'myAppVersion', mine,
    'openRequest', case when req.id is null then null else jsonb_build_object(
      'status', req.status,
      'plan', private.relay_plan_label(coalesce(req.plan_months, 1)),
      'amount', req.fee,
      'reason', req.reason
    ) end
  );
end $$;

revoke all on function public.relay_ai_facts(uuid) from public, anon, authenticated;
grant execute on function public.relay_ai_facts(uuid) to service_role;
