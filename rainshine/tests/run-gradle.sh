#!/usr/bin/env bash
set -euo pipefail
stage="$1"
shift
log="$RUNNER_TEMP/rainshine-$stage.log"
start=$SECONDS
if ./gradlew --profile "$@" 2>&1 | tee "$log"; then
    elapsed=$((SECONDS - start))
    profile="$(python3 rainshine/tests/gradle-profile.py 2>/dev/null || true)"
    printf 'Gradle %s elapsed: %ss; slow tasks: %s\n' "$stage" "$elapsed" "$profile"
    summary="$(printf '%s' "${elapsed}s; ${profile:-task profile unavailable}" | cut -c1-135)"
    gh api "repos/$GITHUB_REPOSITORY/statuses/$GITHUB_SHA" -f state=success -f context="rainshine/$stage-timing" -f "description=$summary" || true
    hits="$(grep -c 'FROM-CACHE' "$log" || true)"
    gh api "repos/$GITHUB_REPOSITORY/statuses/$GITHUB_SHA" -f state=success -f context="rainshine/$stage-cache" -f "description=Gradle cached task hits: $hits"
else
    # Report the actual compiler/configuration errors first, without the generic Gradle help tail.
    mapfile -t errors < <(
        { grep -E '^e: |^w:.*error:|^> Task .*FAILED' "$log" || true
          awk '/^\* What went wrong:/{n=1;next} n>0 && n<=6 {if (length($0)>0) print; n++}' "$log"
          grep -E 'Task .*not found|Cannot locate tasks|Unknown command-line option|tests found for given includes|There were failing tests' "$log" || true
        } | sed -E 's@file://[^ ]*/([^/ ]+\.kt):@\1:@g; s@/home/runner/[^ ]*/([^/ ]+\.kt):@\1:@g' | head -8
    )
    if [ "${#errors[@]}" -eq 0 ]; then errors=("$stage Gradle build failed; see Actions job"); fi
    for i in "${!errors[@]}"; do
        summary="$(printf '%s' "${errors[$i]}" | tr '\r\n' ' ' | cut -c1-135)"
        gh api "repos/$GITHUB_REPOSITORY/statuses/$GITHUB_SHA" -f state=failure -f context="rainshine/$stage-error-$((i+1))" -f "description=$summary" -f "target_url=https://github.com/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID" || true
    done
    exit 1
fi
