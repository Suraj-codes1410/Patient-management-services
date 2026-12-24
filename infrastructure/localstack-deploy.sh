#!/bin/bash
set -euo pipefail

# Deploy in place (creates the stack on first run, updates on subsequent runs)
# instead of issuing an asynchronous delete-stack that can fail or race deploy.
aws --endpoint-url=http://localhost:4566 cloudformation deploy \
    --stack-name patient-management \
    --template-file "./cdk.out/localstack.template.json" \
    --no-fail-on-empty-changeset

aws --endpoint-url=http://localhost:4566 elbv2 describe-load-balancers \
    --query "LoadBalancers[0].DNSName" --output text
