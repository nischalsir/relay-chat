-- Relay v51: packs of one festival show as a bundle. Each pack carries its festival's name and order, so a
-- new festival's bundle needs no app update.
create or replace function private.relay_pack_json(p private.relay_packs, admin boolean) returns jsonb
language sql stable set search_path = '' as $$
  select jsonb_build_object(
    'id', p.id, 'kind', p.kind, 'name', p.name, 'description', p.description,
    'verifiedOnly', p.verified_only, 'version', p.version, 'items', p.items, 'size', p.size_bytes,
    'updatedAt', p.updated_at, 'occasion', p.occasion,
    'bundle', (select o.name from private.relay_occasions o where o.id = p.occasion),
    'bundleOrder', (select o.position from private.relay_occasions o where o.id = p.occasion)
  ) || case when admin then jsonb_build_object('published', p.published) else '{}'::jsonb end
$$;
