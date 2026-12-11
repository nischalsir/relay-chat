-- Two versions of private.relay_set_badge existed: (uid, verified) and (uid, verified, months default 1).
-- A call with two arguments matched both, so relay_admin_set_verified always failed with
-- "function private.relay_set_badge(uuid, boolean) is not unique". The three-argument one does the same with months = 1.
drop function if exists private.relay_set_badge(uuid, boolean);
