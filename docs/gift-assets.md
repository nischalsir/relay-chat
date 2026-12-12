# Gift art and sound still to supply

Relay 2.6.0 ships the full animation framework and a drawn version of every gift: the gift's emoji with its own Compose motion, a full-screen scene for each kind of gift (see below), effects that grow with the tier, and the TikTok-style gift panel. That drawn version is a stand-in, **not final production artwork**.

Finished art drops in without code changes. For each gift, add the files below to `app/src/main/assets/gifts/` (or `ui/src/main/assets/gifts/`) and rebuild. The app uses a file automatically when it exists and falls back to the drawn version when it does not.

- **Animation (needed for all 50):** `gifts/<id>.json`, a Lottie file. Square, transparent background, about 2 to 3 seconds, made to loop cleanly. Keep each file small (under about 150 KB) so the picker stays smooth. Basic and Standard gifts can be simple; Legendary and Ultra should be the richest.
- **Sound (optional):** `gifts/sounds/<id>.ogg` (or `.mp3`), under 2 seconds, normalised quietly. It plays when the gift arrives full screen or is tapped, and only when the ringer is on.
- **Different file name:** set `art_key` (or `sound`) on that gift in `private.gift_catalog` and the app loads that name instead of the id.

The 50 gifts on sale:

| Gift id | Name | Stars | Tier | Category | Motion the stand-in uses |
|---|---|---|---|---|---|
| `little_heart` | Little Heart ❤️ | 1 | Basic | Love | beat |
| `heartbeat` | Heartbeat 💓 | 1 | Basic | Love | beat |
| `chiya` | Chiya 🍵 | 5 | Basic | Special | steam |
| `momo` | Momo 🥟 | 5 | Basic | Special | steam |
| `candy` | Candy 🍬 | 5 | Basic | Celebration | wiggle |
| `hello_wave` | Hello Wave 👋 | 5 | Basic | Special | wiggle |
| `lollipop` | Lollipop 🍭 | 10 | Basic | Celebration | spin |
| `ice_cream` | Ice Cream 🍦 | 10 | Basic | Celebration | wiggle |
| `cookie` | Cookie 🍪 | 10 | Basic | Celebration | spin |
| `butterfly` | Butterfly 🦋 | 10 | Basic | Nature | float |
| `sunflower` | Sunflower 🌻 | 20 | Basic | Nature | bloom |
| `donut` | Donut 🍩 | 20 | Basic | Celebration | spin |
| `kitty` | Kitty 🐱 | 20 | Basic | Animals | wiggle |
| `blown_kiss` | Blown Kiss 😘 | 20 | Basic | Love | float |
| `teddy` | Teddy 🧸 | 30 | Basic | Love | beat |
| `puppy` | Puppy 🐶 | 30 | Basic | Animals | wiggle |
| `rainbow` | Rainbow 🌈 | 30 | Basic | Nature | glow |
| `bouquet` | Bouquet 💐 | 50 | Basic | Love | bloom |
| `gift_box` | Gift Box 🎁 | 50 | Basic | Celebration | wiggle |
| `blooming_rose` | Blooming Rose 🌹 | 50 | Basic | Love | bloom |
| `sky_lantern` | Sky Lantern 🏮 | 50 | Basic | Special | float |
| `headphones` | Headphones 🎧 | 99 | Standard | Luxury | beat |
| `trophy` | Trophy 🏆 | 99 | Standard | Celebration | shine |
| `balloons` | Balloons 🎈 | 99 | Standard | Celebration | float |
| `dancing_star` | Dancing Star 🌟 | 99 | Standard | Fantasy | shine |
| `guitar` | Guitar 🎸 | 199 | Standard | Special | beat |
| `camera` | Camera 📸 | 199 | Standard | Luxury | flash |
| `party_cake` | Party Cake 🎂 | 199 | Standard | Celebration | flicker |
| `party_popper` | Party Popper 🎉 | 199 | Standard | Celebration | burst |
| `rhino` | Rhino 🦏 | 299 | Special | Animals | stomp |
| `madal` | Madal 🥁 | 299 | Special | Special | beat |
| `peacock` | Peacock 🦚 | 299 | Special | Animals | bloom |
| `treasure` | Treasure 💰 | 499 | Special | Luxury | shine |
| `royal_crown` | Royal Crown 👑 | 499 | Special | Luxury | shine |
| `unicorn` | Unicorn 🦄 | 499 | Special | Fantasy | float |
| `diamond_ring` | Diamond Ring 💍 | 999 | Premium | Love | shine |
| `love_letter` | Love Letter 💌 | 999 | Premium | Love | float |
| `fireworks` | Fireworks 🎆 | 999 | Premium | Celebration | burst |
| `sports_car` | Sports Car 🏎️ | 1,499 | Premium | Luxury | drive |
| `motorbike` | Motorbike 🏍️ | 1,499 | Premium | Luxury | drive |
| `yacht` | Yacht 🛥️ | 1,499 | Premium | Luxury | drive |
| `moon_rocket` | Moon Rocket 🚀 | 1,999 | Legendary | Fantasy | launch |
| `helicopter` | Helicopter 🚁 | 1,999 | Legendary | Luxury | float |
| `private_jet` | Private Jet ✈️ | 1,999 | Legendary | Luxury | drive |
| `dream_castle` | Dream Castle 🏰 | 2,999 | Legendary | Fantasy | glow |
| `flying_dragon` | Flying Dragon 🐉 | 2,999 | Legendary | Fantasy | float |
| `royal_elephant` | Royal Elephant 🐘 | 2,999 | Legendary | Animals | stomp |
| `himalaya_sunrise` | Himalaya Sunrise 🏔️ | 5,000 | Ultra | Nature | sunrise |
| `milky_way` | Milky Way 🌌 | 5,000 | Ultra | Fantasy | glow |
| `crown_jewels` | Crown Jewels 💎 | 5,000 | Ultra | Luxury | shine |

High Five (`high_five`) and Thumbs Up (`thumbs_up`) are retired. They need no new art; old chats keep showing their drawn version.

## Full-screen scenes (built in code)

Each gift's motion picks its scene. The scenes are drawn with Compose Canvas, so they need no files; finished Lottie art replaces only the gift in the middle.

| Motion | Scene | Gifts |
|---|---|---|
| drive | Races in from the right with speed lines and a ground glow, idles, speeds off left. The yacht gets waves; the jet climbs diagonally through clouds | Sports Car, Motorbike, Yacht, Private Jet |
| launch | Rises onto the pad, rumbles with smoke, then blasts up through a starfield with a flame and a screen shake | Moon Rocket |
| sunrise | Night sky turns to dawn, the sun climbs behind two mountain ranges with snow caps, birds cross | Himalaya Sunrise |
| bloom | Turns and opens with a spiral of petals | Sunflower, Bouquet, Blooming Rose, Peacock |
| burst | Pops in while fireworks go up and burst with falling sparks | Party Popper, Fireworks |
| float | Drifts in on a gentle path over soft bokeh (clouds for the helicopter and dragon) | Butterfly, Blown Kiss, Sky Lantern, Balloons, Unicorn, Love Letter, Helicopter, Flying Dragon |
| stomp | Drops and bounces three times, squashing, with dust rings and a screen shake on each landing | Rhino, Royal Elephant |
| shine | Flips in like a tossed coin under sweeping spotlights, then glints twice with twinkles | Trophy, Dancing Star, Treasure, Royal Crown, Diamond Ring, Crown Jewels |
| glow | Breathes under aurora bands, with stars for Milky Way and Dream Castle | Rainbow, Dream Castle, Milky Way |
| beat | Beats like a heart with pulse rings and rising hearts or notes | Little Heart, Heartbeat, Teddy, Headphones, Guitar, Madal |
| steam | Wobbles with steam wisps rising | Chiya, Momo |
| wiggle, flicker | Jelly wobble with falling confetti | Candy, Hello Wave, Ice Cream, Kitty, Puppy, Gift Box, Party Cake |
| spin | Spins in twice with swirling arcs and orbiting sparkles | Lollipop, Cookie, Donut |
| flash | Three camera flashes and iris lines | Camera |

Tiers add on top: Standard dims the chat, Special adds light rays, Premium adds a shock ring, a camera zoom and the name and price under the gift, Legendary adds glitter, Ultra adds a second act with a flash and a shake. Scenes run 2.6 to 6.2 seconds by tier.

## Reference recordings that would help match TikTok's feel

I could not watch TikTok from here, so the timing above is my own design, not measured from TikTok. Screen recordings from a phone (with sound) of these would let the timing and layout be matched closely. Use them only as a timing reference; Relay keeps its own art and colours.

1. Opening the gift panel in a LIVE, scrolling its pages and switching tabs.
2. Tapping a gift, then its Send button inside the cell.
3. The combo: sending a cheap gift (Rose) 5 to 10 times quickly, showing the combo button and the ×N counter on the side banner.
4. A cheap gift arriving (side banner only).
5. A mid-price gift arriving full screen.
6. Two or three of the biggest gifts arriving full screen (a car, a plane or a lion style gift), from start to finish.
7. Two gifts arriving close together, to see how they queue.

## Art and sound still needed

- 50 Lottie files, one per gift (list above). The richest effort should go to the 15 gifts from Premium up.
- Optional sounds per gift, or one short sound per scene type (14) as a cheaper start.
- An app icon style coin for Stars if the drawn StarCoin should be replaced.
