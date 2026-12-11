# Pressure curve: what the graph shows

Date: 2026-12-11. This changes the pressure page from [phase3.md](phase3.md). The daemon's math is unchanged.

## The problem

The Staedtler Mars Lumograph Digital never reports a pressure between 0 and about half the axis. The first report after contact is already near 0.5, so the thinnest line it can draw is a half-pressure line.

The fix that worked was dragging the curve to roughly `f(x) = x - 0.2`. In the old UI that put the left point at (0.2, 0), with a flat run along the bottom from 0 to 0.2. The graph read as "you now have to press past 20% before anything happens". Nothing like that happened. The pen drew from the same contact as before, only with thinner lines.

## Why the old graph misled

The graph and the daemon always computed the same numbers. The left point's X was written as `pressure.deadzone`, the right point's X as `pressure.ceiling`, and the curve was rescaled into that span. In `pressure_out`, input below the deadzone sends the curve's start Y, input above the ceiling sends its end Y, and input between them follows the Bézier.

What the graph got wrong was what a deadzone means. The daemon does not touch `BTN_TOUCH`. Contact comes from the tablet and passes straight through. Input below the deadzone still touches and still draws. It only sends 0 pressure. Whether 0 pressure leaves a mark is up to the drawing app.

With the Lumograph, the region below 0.2 is never reached, because the pen jumps straight to 0.5. All that is left of `f(x) = x - 0.2` is the downward shift. Contact sends 0.3 instead of 0.5, so lines get thinner. The fix was a pressure offset. The graph drew it as a trigger threshold.

## What the graph does now

- The end points sit on x = 0 and x = 1 and only move up and down. There is no deadzone handle any more.
- Every point can go from -0.5 to 1.5. The shaded band below the 0 line is "sent as 0", and the band above 1 is "sent as full".
- The dashed line is the curve as dragged. The solid line is what the daemon sends: the same curve clamped to 0..1.
- The readout under the graph says where output is stuck at 0, and stresses that the pen still touches there. It also says where output reaches full pressure, or what the lightest touch and a full press send when it never clamps.

The Lumograph fix is now drawn as it behaves: a straight line from (0, -0.2) to (1, 0.8). It crosses the 0 line at 20%, every press loses 0.2, and the readout says "Up to 20% sends 0, still touching. A full press sends 80%."

A heavier correction pulls the left end lower, or pulls the first middle point down with it. A line from (0, -0.5) to (1, 1) sends 0.25 at the Lumograph's first contact.

## Config

The app now always writes `"deadzone": 0` and `"ceiling": 1`, plus eight curve numbers with the first X at 0 and the last X at 1. The Y values may be outside 0..1:

```json
"pressure": { "curve": [0, -0.2, 0.3333, 0.1333, 0.6667, 0.4667, 1, 0.8], "deadzone": 0, "ceiling": 1 }
```

`stylusctld` already accepted this and already clamped the output, so a module built before this change runs the new config unchanged. `deadzone` and `ceiling` are still read for hand-written configs, and still mean "flat below / above this input". The tests `shifted *`, `above *` and `legacy equals shifted` in `test_pressure_curve` cover this.

## Old configs

When a feel with a deadzone above 0 or a ceiling below 1 is shown, the app moves each end point to x = 0 or x = 1. It slides the point along its own tangent, toward the nearest middle point. The result is clamped to -0.5..1.5, and the feel in memory is updated to match, so the next save writes what the graph shows.

- A straight line converts exactly. The old Lumograph setting (deadzone 0.2, curve rescaled into 0.2..1) sends the same pressure before and after.
- A bent curve converts close, not exactly. A flat start above 0 (old start point at, say, (0.2, 0.1)) becomes a slope that keeps going down to the left. Check the graph once after updating.
- Nothing is written until Save.
