#!/bin/sh
# Replays the portfolio scenarios deterministically against test fixtures.
set -eu
cd "$(dirname "$0")/../backend"
printf '%s\n' 'Clear queries, unsupported requests, multiple clarifications, and contextual follow-ups'
printf '%s\n' 'PostgreSQL execution, SQL policy and restricted-role checks'
exec ./mvnw -B verify \
  -Dtest=IntentExtractionServiceTest,ClarificationServiceTest,FollowUpResolverTest \
  -Dit.test=ConversationManagementIT,EndToEndOrchestrationIT,SqlSecurityIT
