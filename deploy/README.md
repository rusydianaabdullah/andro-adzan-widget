# Play Store assets

Everything the Play Console asks for on a first submission. See `../RELEASE.md` for the build
and signing side.

```
deploy/
  listing/en-US.md                     app name, descriptions, what's new, console answers
  listing/id-ID.md                     the same, in Bahasa Indonesia
  graphics/icon-512.png                512×512 app icon
  graphics/feature-graphic-1024x500.png
  screenshots/phone/                   7 × 1080×2160
  screenshots/tablet-7/                7 × 1200×1920
  screenshots/tablet-10/               7 × 1600×2560
  capture.sh                           regenerates the screenshots from an emulator
```

## Screenshots

Play wants 2–8 per form factor; seven are here, each showing a different part of the app: prayer
times, the month widget, the calendar, event groups, calculation and widget settings, the qibla
compass, and the about screen. Upload them in that order — the first two are what most people
see.

The 1.14 set was rendered from the app's own code in Robolectric rather than on an emulator,
with the date fixed to 4 March 2027; the status bar was added afterwards. `06-qibla.png` is
still the older emulator shot. `02-month-widget.png` places real widget renders on a plain
background.

Phone shots are 1080×2160, exactly 2:1. The emulator's native 1080×2424 is 2.24:1, which is
past the ratio Play accepts for phone screenshots, so `capture.sh` resizes the display first.

To regenerate after a UI change:

```bash
./build.sh install && ./deploy/capture.sh all
```

It needs one running emulator and drives everything else itself — status bar frozen to a clean
10:30 / full battery / wifi-only, the tablet form factors produced by resizing that same
emulator with `wm size` and `wm density`. It restores the display on exit.

The screenshots were taken with the location set to Jakarta and a city name typed in; a fresh
emulator will show empty coordinates until you set them.

## Icon

`icon-512.png` is the adaptive icon flattened: the emerald mark from
`app/src/main/res/mipmap-xxxhdpi/ic_launcher_foreground.webp` on `#0B1220`, the same background
the launcher uses. Play draws its own rounded corners, so the source is a full square with no
transparency and no pre-applied mask.

## Still to produce by hand

- **Privacy policy URL** — required for the listing, and required again in Data Safety. The
  honest version is short: the app collects nothing and has no internet permission.
- Anything you want beyond the seven screenshots per size, such as the widgets on a real home
  screen. `capture.sh` cannot take that one, or `02-month-widget.png`: placing a widget can't be
  scripted.
