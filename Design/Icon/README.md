# BudHop icon

The source artwork for the app icon and the menu bar glyphs.

| File | What it is |
|---|---|
| `Mark.svg` | The single-colour mark |
| `Mark-Colour.svg` | The flat app artwork |
| `AppIcon.png`, `AppIcon-Dark.png` | The Mac icon, light and dark, with the Mac icon margin |
| `AppIcon.icon` | Icon Composer document: shell and blade as separate glass layers |
| `Earbuds.xcassets` | The 18 pt menu bar templates: connected, connecting (dotted), disconnected (slashed) |
| `Preview.png` | The colour choices before system effects |

## Where they are used

| Place | Source |
|---|---|
| Mac app icon | `Sources/Resources/AppIcon.icns`, made from `AppIcon.png` |
| Mac menu bar | `Sources/Resources/Earbuds*.svg`, copied from `Earbuds.xcassets` |
| Android launcher and notification icon | `android/app/src/main/res/drawable/ic_*.xml`, the same paths as vector drawables |

`build.sh` uses the static `.icns`. `AppIcon.icon` needs Xcode to compile; check it in Icon Composer before shipping it.
