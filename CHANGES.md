# Changes from ShieldAFR 1.1.0

Modified December 2026. The original is copyright Johanst21 and GPLv3, and so is this version.

## Fixed

- The next episode is measured even when it starts right away. Before, a timer restarted every second.
- An ad's frame rate no longer sticks for the whole movie.
- Reopen no longer goes back to 60 Hz while a video loads, which could reopen it again and again.
- "Don't switch" no longer shows the overlay over and over.
- Fixed + Reopen now works for videos faster than the fixed rate. Before, they looked like 24 fps.
- Names of other apps' windows are passed to system commands safely. Before, a malicious app on the
  same device could have used its window name to run commands.
- The manual test can no longer overlap with automatic switching.
- If the debugging connection is lost for 30 seconds, the TV returns to its normal rate.

## New

- Frame rates are recognized from the pattern of frames, not an average.
- Remembered videos switch sooner.
- Direct switching changes to Pause & switch if an app keeps quitting because of it.
- A new badge, with position, size, look, background, timing and preview.
- A settings screen, and Fast, Balanced and Light detection.
- A warning if ShieldAFR is running too.

## Removed

- The frame rate overlay for apps that TrueFrameRate isn't switching.
- The experimental 23.976 versus 24.000 readout.
- Copied settings: this app has its own ID, so it starts fresh next to ShieldAFR.
