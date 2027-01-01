# A/B Test

A test answers one question. The plan is written before the start, and the result is read by the plan.

## Plan
Show it as one table:

| field | how to settle it |
|---|---|
| decision | what you will do if it wins, and what if it does not |
| guess | one sentence with a direction and a size |
| one change | exactly one thing differs, all else stays |
| split | the platform's own test tool splits people by chance. Before and after is weaker: season, price and other changes mix in. Say so |
| main number | orders or leads per visitor. Likes and clicks only when they are the goal |
| safety stop | the spend or the drop at which it ends early |
| smallest useful gain | less than this would not change the decision |
| end | a date or number of visitors, fixed now |

**How many visitors.** Calculate with code (two shares, 80% power, 5% significance) from the present rate and the smallest useful gain. Rough check, per
version: 16 x rate x (1 - rate) / (difference in rate)^2. Example: from 4% to 5% needs about 6,900 visitors in each version. Divide by the daily visitors, round up to whole weeks,
and name the assumptions. If that takes months, say that this test cannot decide it: test a bigger change, use a number that happens more often, or simply decide.

## Read the result
1. **Was it fair?** The planned time ran, the split was as planned, nothing else changed, late orders are in. If not: "not readable, because".
2. **How big?** Both rates, the difference, and its range (95% interval), calculated with code.
3. **Decide.** Use it, run longer only if the plan said so, or drop it. If the range includes zero, the answer is "not decided", not "a small win".

## Traps
- Stopping on a good day. The plan decides the end.
- Five versions or ten numbers at once: one of them looks good by chance.
- A result for one group of people is true for that group.
- On small numbers a difference is mostly luck: 3 orders against 5 says nothing.

_Adapted from Madison (https://github.com/zernio-dev/madison), Copyright 2026 ZERNIO SOFTWARE SL, Apache License 2.0; changed for Zauric._
