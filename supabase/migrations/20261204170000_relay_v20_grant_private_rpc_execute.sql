-- Grant EXECUTE on the underlying private.* RPC implementations so the
-- SECURITY INVOKER public.* wrappers can call them as `authenticated`.
grant execute on function private.set_status_note(text) to authenticated;
grant execute on function private.get_status_notes() to authenticated;
grant execute on function private.get_close_friends() to authenticated;
grant execute on function private.set_close_friend(uuid, boolean) to authenticated;
grant execute on function private.get_my_devices() to authenticated;
grant execute on function private.revoke_device(text) to authenticated;
grant execute on function private.set_profile_accent(text) to authenticated;
grant execute on function private.claim_referral(text) to authenticated;
grant execute on function private.get_referral_stats() to authenticated;
