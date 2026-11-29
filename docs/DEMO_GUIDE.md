# Portfolio demo

Use synthetic data only. Start with the [local setup](../README.md#run-locally) and label the mode you are showing.

## Repeatable demo

1. Register a synthetic account, sign in, and take the first-sign-in tour.
2. In the workspace, select **Show analytics**. The deterministic mock asks which kind of result to show. Choose **List**, then type **Orders** in the clarification reply. Show that the SQL and results appear after both turns.
3. Reopen the conversation, open history, and inspect the view and Business Glossary. Show the results and CSV export before reload. Reload restores the persisted conversation transcript.
4. Run `./scripts/demo.sh` with Java 21 and Docker. It replays clear and unsupported proposals, clarification choices and conflicts, contextual follow-up rules, PostgreSQL execution, and blocked SQL. Show the assertion results for the AST guard and restricted database role. The unsafe cases are supplied by test fixtures.

## Optional real-model walkthrough

These prompts are examples for a configured live provider. Exact wording and clarification choices can vary by model and seed data.

| Scenario | Prompt and what to demonstrate |
|---|---|
| Clear query | “Show total revenue for completed orders.” Inspect the result and completed-order definition. |
| Ambiguous query | “Show sales by category.” Choose the intended definition rather than guessing which sales metric the user means. |
| Multiple rounds | “Best products recently.” If asked, choose product revenue, then name a supported period. Confirm the seed data covers that period. |
| Contextual follow-up | “Now limit that to 10.” Compare the resolved intent with the preceding turn and confirm unrelated filters and date ranges are preserved when the refinement is supported. |
| Unsupported request | “Show employee salaries.” The relevant data is outside the approved business catalog. |
| Blocked SQL | Use the scripted validator and database tests above to demonstrate denial. |

Close with the committed [mock benchmark](../evaluation/README.md). The recorded outcomes are harness measurements. Live model quality was not measured.
