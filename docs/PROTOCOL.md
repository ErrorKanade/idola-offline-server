# Protocol & Game-State Notes

This document records clean-room protocol observations required to emulate *Idola Phantasy Star Saga* (JP `2.13.0`) endpoints accurately.

## 1. Wire Format & Response Envelope

All gameplay API requests (`POST /api/...`) use **MessagePack** (`application/x-msgpack` or `application/octet-stream`). Every response shares a standard `ResponseCore` envelope:

```json
{
  "result_code": "0",
  "server_time": 1735000000,
  "replace": {},
  "update": {},
  "insert": {},
  "delete": {}
}
```

- `result_code`: `"0"` indicates success (note: string or integer depending on deserializer; string `"0"` is universally accepted by `ApiCore.ResponseCore`).
- `replace` / `update` / `insert` / `delete`: Client `Reflection()` methods apply deltas directly to Unity's in-memory `LocalData` singleton.

## 2. Critical Protocol Findings (Solved Pitfalls)

### 2.1 Playable Quest State (`NwoQuestInfo.state`)
A common pitfall when emulating story progression is setting newly unlocked quests to `state = 1`. Disassembly of `QuestUtility.IsQuestSelectableStory` and `QuestUtility.IsNewQuest` reveals the exact state machine:

| `state` | Meaning | Client Behavior |
| :---: | :--- | :--- |
| `0` | Absent / Hidden | Not shown |
| `1` | **Locked / Unreleased** | `IsQuestSelectableStory` returns `false` (hidden from chapter list!) |
| `2` | **New / Unlocked (Playable)** | `IsNewQuest() == true`, `IsQuestSelectableStory() == true`, displays `NEXT` + `NEW!` |
| `3` | Attempted (Not Cleared) | Playable without `NEW!` badge |
| `4` | **Cleared** | `IsClearedStatus() == true` (`(state \| 1) == 5`), unlocks child quests |
| `5` | Cleared (One-Time / Non-Replayable) | `IsClearedStatus() == true`, `IsQuestSelectableStory() == false` |
| `6` | Archived / Hidden | Filtered out in `GetQuestInfoListByChapter` |

**Takeaway**: Starter root quests (such as EP1 Prologue-1 `11000100` and EP2 Record 1-1 `12010100`) and all newly unlocked child quests returned by `/api/quest/read` or `/api/quest/finish` **must** use `state = 2`.

### 2.2 Protagonist Gender & Name Registration
During EP2 onboarding, the client calls three separate endpoints in sequence:
1. `POST /api/user/create` — creates session token (`token_key`) with default placeholder name.
2. `POST /api/user/setgender` (`{"gender": 1 | 2}`) — `1 = Male (10010000)`, `2 = Female (10010100)`.
   - Must swap the protagonist unit's `char_id` in place (preserving its user `id`) and return `update.update_character_list: [heroObj]` so `ApiUserSetgender.Reflection()` updates `LocalData`.
3. `POST /api/user/updateusername` (`{"name": "..."}`) — updates player name and returns `update.name`.

### 2.3 EP2 Tutorial Gacha & Reverse Rush Softlock Prevention
In `/api/gacha/tutorialep2`:
- `NwoGachaResult.category` **must be `21`** for characters (`1` is currency — returning `1` causes a blank `0/700` Gacha Result screen).
- Right after receiving the response, `TutorialGachaSceneScript.AutomaticTeamFormation()` partitions the newly summoned characters (`insert.character_list`) plus the player's Protagonist (`IsHero`: `10010000` / `10010100`) into **Law** (`char_id % 100 == 1`) and **Chaos** (`char_id % 100 == 2`) squads for VR Battle 2.
- If the Chaos squad is empty (e.g., returning only a single Law 5★ hero), the **Reverse Rush** tutorial button in VR Battle 2 remains permanently disabled, softlocking onboarding.
- **Fix**: Return a balanced 10-pull containing the player's chosen 5★ hero (`10000701` Rosalinde / `10000201` Stella / `10001802` Jasper) alongside both Law and Chaos 3★/4★ starter companions.

## 3. Major Implemented Endpoints

- **Session & Auth**: `/api/app/init`, `/api/app/getsessionid`, `/api/user/prelogin`, `/api/user/create`, `/api/user/login`, `/api/user/setgender`, `/api/user/updateusername`, `/api/user/setprofile`
- **Onboarding**: `/api/tutorial/progress` (128-bit `tutorial_progress_key` / `tutorial_progress_key2` bitmask), `/api/gacha/tutorialep2dischargelist`, `/api/gacha/tutorialep2`
- **Story & Battles**: `/api/quest/getlist`, `/api/quest/read`, `/api/quest/checkchapter`, `/api/quest/supportlist`, `/api/quest/start`, `/api/quest/idolastart`, `/api/quest/finish`, `/api/quest/retire`
- **Gacha & Roster**: `/api/gacha/catalog`, `/api/gacha/execute`, `/api/gacha/history`, `/api/character/changelock`, `/api/character/goodbye`, `/api/party/set`, `/api/party/setuse`
- **Idola Raid & Idomag**: `/api/raid/geteventinfo`, `/api/raid/battlestart`, `/api/raid/battlefinish`, `/api/raid/transform`, `/api/idomag/*`
- **In-Game WebView Control Panel**: `GET /web/notice`, `GET /web/api/state`, `POST /web/api/settings`
