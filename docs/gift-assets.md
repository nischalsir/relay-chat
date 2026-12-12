# Gift art and sound still to supply

Relay 2.6.0 ships the full animation framework and a drawn version of every gift: the gift's emoji with its own Compose motion, effects that grow with the tier, and the full-screen moment. That drawn version is a stand-in, **not final production artwork**.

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
