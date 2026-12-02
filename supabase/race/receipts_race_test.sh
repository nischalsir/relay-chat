#!/usr/bin/env bash
# Two phones say they have a file at the same moment. The last receipt must still let the file leave R2.
# Runs against the local stack: needs two real connections, which pgTAP cannot give.
# Usage: supabase/race/receipts_race_test.sh [db container name]
set -euo pipefail
DB="${1:-supabase_db_talkora}"
sql() { docker exec -i "$DB" psql -U postgres -d postgres -v ON_ERROR_STOP=1 -qAt "$@"; }

A=00000000-0000-0000-0000-0000000000f1
B=00000000-0000-0000-0000-0000000000f2
C=94000000-0000-0000-0000-000000000001
M=94000000-0000-0000-0000-000000000002
P="$C/$A/$M/f1"

cleanup() {
  sql -c "delete from private.file_deletions where path = '$P'; delete from private.uploads where path = '$P';
    delete from private.messages where id = '$M'; delete from private.conversations where id = '$C';
    delete from auth.users where id in ('$A', '$B');" >/dev/null || true
}
trap cleanup EXIT
cleanup

sql -c "insert into auth.users (id, email, email_confirmed_at) values ('$A', 'race-a@example.com', now()), ('$B', 'race-b@example.com', now());
  insert into private.conversations (id, type, direct_key) values ('$C', 'direct', 'race-test');
  insert into private.conversation_members (conversation_id, user_id) values ('$C', '$A'), ('$C', '$B');
  insert into private.messages (id, conversation_id, seq, change_seq, sender_id, type, media)
    values ('$M', '$C', 1, 1, '$A', 'image', jsonb_build_object('path', '$P'));
  insert into private.uploads (path, user_id, size, mime, done) values ('$P', '$A', 10, 'image/jpeg', true);
  insert into private.media_recipients (message_id, user_id, device_id) values ('$M', '$B', 1), ('$M', '$B', 2);" >/dev/null

as_b="set local role authenticated; select set_config('request.jwt.claims', '{\"sub\": \"$B\", \"role\": \"authenticated\"}', true);"
# Phone 1 reports and holds its transaction open; phone 2 reports meanwhile.
sql -c "begin; $as_b select media_received('$P', 1); select pg_sleep(3); commit;" >/dev/null &
first=$!
sleep 1
sql -c "begin; $as_b select media_received('$P', 2); commit;" >/dev/null
wait "$first"

gone=$(sql -c "select files_gone_at is not null from private.messages where id = '$M'")
queued=$(sql -c "select count(*) from private.file_deletions where path = '$P'")
if [ "$gone" = "t" ] && [ "$queued" = "1" ]; then
  echo "ok - receipts arriving together still retire the file"
else
  echo "not ok - receipts arriving together left the file (gone=$gone queued=$queued)"
  exit 1
fi
