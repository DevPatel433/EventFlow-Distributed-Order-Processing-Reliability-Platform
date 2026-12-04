# AI-assisted development: how generated code is verified

AI tools were used to scaffold this project. Generated code is treated as an untrusted contribution from a fast
junior engineer: useful, never merged on faith.

## Verification workflow (apply to every AI-assisted change)
1. **Read it line by line** and be able to explain every decision. If I can't, I rewrite or simplify it.
2. **Run the tests**, then add a test that fails without the change (guarantees are proven by integration tests, e.g. the oversell test).
3. **Break it on purpose**: use the chaos endpoint, kill the app mid-flow, restart LocalStack, send duplicate requests.
4. **Check the dangerous areas manually**: transaction boundaries, idempotency, auth rules, SQL, secrets, logging of PII.
5. **Dependency and secret scanning** in CI (Trivy, Dependabot); verify versions/APIs against official docs rather than trusting the model's memory.
6. **PR review checklist** (`.github/pull_request_template.md`) completed before merge.

## Log (fill this in as you build; this is your interview evidence)
| Date | What AI produced | What I found wrong/risky | What I changed |
|---|---|---|---|
| | e.g. initial scaffold | e.g. compile error in X; `findTop50` + fetch join paginates in memory | e.g. removed fetch join, added batch fetch |
