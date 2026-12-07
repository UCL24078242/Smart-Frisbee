## 2026-11-23T09:39:24Z

Sender: `7a09b8c4-a672-4401-8a3d-6fe70e816843`
Task: Audit TelemetryCanvas Gesture & State Lifecycle Edge Cases for M4 Iteration 2.

1. Check what happens if `TelemetryCanvas` switches tabs (`Orientation` -> `Speed` -> `Spin` -> `Accel`) or switches flights (`flightId` changes) while `viewport` or `scrubbedIndex` is remembered in `TelemetryChartCard` or `FlightDetailScreen`.
2. Check if `timesSec` identity changes on recomposition (e.g., if `TelemetryChartCard` rebuilds `timesSec` every recomposition vs `remember(samples)`) and whether `timesSec` as a `pointerInput` key would STILL cancel gestures on recomposition! (CRITICAL CHECK!)
3. Recommend the exact `remember` / `pointerInput` key strategy so neither `viewport` updates NOR recomposition of `timesSec` ever cancels an active pinch/pan/scrub gesture, while legitimately resetting/updating when `samples` actually change.

Output: `.agents/teamwork/android_explorer_m4_iter2_3/handoff.md` and notify via `send_message`.
