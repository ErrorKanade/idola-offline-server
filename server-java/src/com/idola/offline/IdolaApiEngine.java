package com.idola.offline;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Complete pure-Java port of server/idola_server.py (JP 2.13.0 Offline Server).
 * Supports all 59 API routes + api_schemas.json catch-all + persistent save_data.json & achievements.json.
 */
public final class IdolaApiEngine {
    private final StorageBackend storage;
    private final Object saveLock = new Object();
    private final Random rng = new Random();

    private JSONObject saveData;
    private JSONObject achievementsData;
    private JSONObject symbolMaster;
    private JSONObject shopData;
    private JSONArray gachaBanners;
    private JSONObject specialQuests;
    private JSONObject idolaMap;
    private JSONObject apiSchemas;
    private JSONObject charGachaPool;
    private JSONObject symbolGachaPool;
    private JSONObject questMaster;
    private JSONArray cachedAllClearedQuests;
    private long nextQuestBattleId = 500001L;
    private long activeQuestBattleId = 0L;
    private long activeQuestId = 0L;
    private int activeQuestPartyNo = 1;

    private File saveFile;
    private File achievementsFile;

    public IdolaApiEngine(StorageBackend storage) {
        this.storage = storage;
    }

    public synchronized void initialize() throws Exception {
        File saveDir = storage.getWritableSaveDir();
        if (!saveDir.exists()) saveDir.mkdirs();
        boolean encryptedMode = false;
        saveFile = new File(saveDir, "save_data.json");
        achievementsFile = new File(saveDir, "achievements.json");

        String initStarter = StorageBackend.IO.readBundledText(storage, "starter_save.json");
        String initVeteran = StorageBackend.IO.readBundledText(storage, "save_data.json");
        if (!saveFile.exists()) {
            String seed = (initStarter != null && initStarter.length() > 2) ? initStarter : initVeteran;
            if (seed != null && seed.length() > 2) {
                JSONObject seedObj = new JSONObject(seed);
                if (seedObj.optLong("profile_id", 0) <= 0) {
                    seedObj.put("profile_id", 100000000L + rng.nextInt(899999999));
                }
                writeSavePayload(saveFile, "save_data.dat", seedObj.toString());
            }
        }

        String initAch = StorageBackend.IO.readBundledText(storage, "achievements.json");
        if (!achievementsFile.exists() && initAch != null && initAch.length() > 2) {
            writeSavePayload(achievementsFile, "achievements.dat", initAch);
        }

        symbolMaster = loadBundledObject("symbol_master.json", defaultSymbolMaster(), encryptedMode);
        shopData = loadBundledObject("shop_data.json", new JSONObject("{\"exchange_shop_list\":{\"shop_dict\":{}},\"event_exchange_list\":[],\"symbol_shop_list\":[],\"catalog\":{}}"), encryptedMode);
        gachaBanners = loadBundledArray("gacha_banners.json", encryptedMode);
        specialQuests = loadBundledObject("special_quests.json", new JSONObject("{\"active_special_quests\":[],\"history_special_quests\":[]}"), encryptedMode);
        idolaMap = loadBundledObject("idola_map.json", new JSONObject(), encryptedMode);
        apiSchemas = loadBundledObject("api_schemas.json", new JSONObject(), encryptedMode);
        charGachaPool = loadBundledObject("char_gacha_pool.json", defaultCharGachaPool(), encryptedMode);
        symbolGachaPool = loadBundledObject("symbol_gacha_pool.json", new JSONObject("{\"all\":{},\"soul\":{}}"), encryptedMode);
        questMaster = loadBundledObject("quest_master.json", new JSONObject("{\"quests\":{},\"chapters\":{},\"tutorial_phase_bits\":{},\"starter_root_quests\":[11000100],\"all_quest_ids\":[],\"all_chapters\":[],\"all_scenarios\":[],\"all_release_ids\":[],\"all_known_chars\":[],\"all_known_symbols\":[],\"mob_enemies\":[30000100],\"battle_fields\":[1]}"), encryptedMode);

        loadSaveLocked();
        if (saveData.optLong("profile_id", 0) <= 0) {
            saveData.put("profile_id", 100000000L + rng.nextInt(899999999));
            persistSaveLocked();
        }
        loadAchievementsLocked();
        storage.logInfo("Engine ready: mode=" + saveData.optString("save_mode", "starter")
                + ", pid=" + saveData.optLong("profile_id", 0)
                + ", chars=" + (saveData.optJSONArray("char_list") != null ? saveData.optJSONArray("char_list").length() : 0)
                + ", banners=" + gachaBanners.length());
    }

    public File getSaveFile() {
        return saveFile;
    }

    private void writeSavePayload(File f, String logicalName, String jsonText) throws IOException {
        StorageBackend.IO.writeFileTextAtomic(f, jsonText);
    }

    private String readSavePayload(File f, String logicalName) throws IOException {
        return StorageBackend.IO.readFileText(f);
    }

    private JSONObject loadBundledObject(String name, JSONObject fallback, boolean strict) throws Exception {
        try {
            String txt = StorageBackend.IO.readBundledText(storage, name);
            if (txt != null && txt.trim().startsWith("{")) {
                return new JSONObject(txt);
            }
            if (strict) throw new IOException("Missing required asset: " + name);
        } catch (Exception e) {
            if (strict) throw e;
            storage.logWarn("Failed to load bundled " + name + ": " + e.getMessage());
        }
        return fallback;
    }

    private JSONArray loadBundledArray(String name, boolean strict) throws Exception {
        try {
            String txt = StorageBackend.IO.readBundledText(storage, name);
            if (txt != null && txt.trim().startsWith("[")) {
                return new JSONArray(txt);
            }
            if (strict) throw new IOException("Missing required array asset: " + name);
        } catch (Exception e) {
            if (strict) throw e;
            storage.logWarn("Failed to load bundled " + name + ": " + e.getMessage());
        }
        return new JSONArray();
    }

    private static JSONObject defaultSymbolMaster() throws JSONException {
        return new JSONObject("{\"char_goodbye_by_rarity\":{\"1\":[],\"2\":[],\"3\":[[600000100,2]],\"4\":[[600000101,2]],\"5\":[[600000102,2]],\"6\":[[600000102,4]]},\"symbol_rarelity\":{},\"symbols\":{}}");
    }

    private static JSONObject defaultCharGachaPool() throws JSONException {
        return new JSONObject("{\"3\":[{\"char_id\":10000601,\"element\":3,\"rarelity\":3}],\"4\":[{\"char_id\":10001401,\"element\":3,\"rarelity\":4}],\"5\":[{\"char_id\":10000201,\"element\":2,\"rarelity\":5}]}");
    }

    private static String uuidHex() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static long nowSec() {
        return System.currentTimeMillis() / 1000L;
    }

    private static JSONObject deepCopyObj(JSONObject src) throws JSONException {
        return src == null ? new JSONObject() : new JSONObject(src.toString());
    }

    private JSONObject defaultSaveData() throws JSONException {
        long now = nowSec();
        JSONObject d = new JSONObject();
        d.put("profile_id", 100000001);
        d.put("uuid", UUID.randomUUID().toString());
        d.put("name", "イドラ");
        d.put("birth_month", 1);
        d.put("birth_day", 1);
        d.put("gender", 1);
        d.put("element", 1);
        d.put("rank", 50);
        d.put("exp", 0);
        d.put("sum_exp", 100000);
        d.put("stamina", 100);
        d.put("stamina_last_change_time", now);
        d.put("raid_stamina", 5);
        d.put("raid_stamina_last_change_time", now);
        d.put("ant_stamina", 5);
        d.put("ant_recovery_count", 0);
        d.put("avator_character_id", 100001);
        d.put("profile_comment", "Offline Preservation Server");
        d.put("token_key", uuidHex());
        d.put("session_id", uuidHex());
        d.put("session_key", uuidHex());
        d.put("tutorial_progress_key", 999999L);
        d.put("tutorial_progress_key2", 999999L);
        d.put("ant_tutorial_progress_key", 999);
        d.put("idomag_tutorial_progress_key", 999);
        d.put("res_version", "2.13.0");
        return d;
    }

    private void loadSaveLocked() throws JSONException {
        JSONObject merged = defaultSaveData();
        String loadedText = null;
        if (saveFile.exists()) {
            try {
                loadedText = readSavePayload(saveFile, "save_data.dat");
            } catch (Exception e) {
                storage.logWarn("Save integrity check failed, restoring initial save: " + e.getMessage());
                try {
                    loadedText = StorageBackend.IO.readBundledText(storage, "save_data.json");
                } catch (Exception ignored) {}
            }
        }
        if (loadedText != null && loadedText.trim().startsWith("{")) {
            try {
                JSONObject loaded = new JSONObject(loadedText);
                Iterator<String> it = loaded.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    merged.put(k, loaded.get(k));
                }
            } catch (Exception e) {
                storage.logWarn("Failed parsing save data: " + e.getMessage());
            }
        }
        saveData = merged;
    }

    private void persistSaveLocked() {
        try {
            writeSavePayload(saveFile, "save_data.dat", saveData.toString());
        } catch (IOException e) {
            storage.logWarn("Failed writing save data: " + e.getMessage());
        }
    }

    private void loadAchievementsLocked() throws JSONException {
        JSONObject fallback = new JSONObject("{\"gold_trophy\":120,\"silver_trophy\":240,\"copper_trophy\":360,\"achievement_list\":[]}");
        if (achievementsFile.exists()) {
            try {
                achievementsData = new JSONObject(readSavePayload(achievementsFile, "achievements.dat"));
                return;
            } catch (Exception e) {
                storage.logWarn("Failed loading achievements data: " + e.getMessage());
            }
        }
        achievementsData = fallback;
    }

    private void persistAchievementsLocked() {
        try {
            writeSavePayload(achievementsFile, "achievements.dat", achievementsData.toString());
        } catch (IOException e) {
            storage.logWarn("Failed writing achievements data: " + e.getMessage());
        }
    }

    private static int calcPartyRank(long val) {
        if (val >= 160000) return 12;
        if (val >= 140000) return 11;
        if (val >= 120000) return 10;
        if (val >= 100000) return 9;
        if (val >= 85000) return 8;
        if (val >= 70000) return 7;
        if (val >= 55000) return 6;
        if (val >= 42000) return 5;
        if (val >= 30000) return 4;
        if (val >= 20000) return 3;
        if (val >= 10000) return 2;
        return 1;
    }

    private static long firstLong(JSONArray arr) {
        return (arr != null && arr.length() > 0) ? arr.optLong(0, 0) : 0;
    }

    private static void recomputePartyStrength(JSONObject p, JSONObject save) throws JSONException {
        Map<Long, Long> cMap = new HashMap<Long, Long>();
        JSONArray chars = save.optJSONArray("char_list");
        if (chars != null) {
            for (int i = 0; i < chars.length(); i++) {
                JSONObject c = chars.optJSONObject(i);
                if (c != null) cMap.put(c.optLong("id", 0), firstLong(c.optJSONArray("strength_value_list")));
            }
        }
        Map<Long, Long> sMap = new HashMap<Long, Long>();
        JSONArray syms = save.optJSONArray("symbol_list");
        if (syms != null) {
            for (int i = 0; i < syms.length(); i++) {
                JSONObject s = syms.optJSONObject(i);
                if (s != null) sMap.put(s.optLong("user_symbol_id", 0), firstLong(s.optJSONArray("strength_value_list")));
            }
        }
        Map<Long, Long> imMap = new HashMap<Long, Long>();
        JSONArray ims = save.optJSONArray("idomag_list");
        if (ims != null) {
            for (int i = 0; i < ims.length(); i++) {
                JSONObject im = ims.optJSONObject(i);
                if (im != null) imMap.put(im.optLong("idomag_id", 0), firstLong(im.optJSONArray("strength_value_list")));
            }
        }

        long totalSv = 0;
        String[] sides = {"law", "chaos"};
        for (String sk : sides) {
            JSONArray members = p.optJSONArray(sk);
            if (members != null) {
                for (int i = 0; i < members.length(); i++) {
                    JSONObject m = members.optJSONObject(i);
                    if (m == null) continue;
                    Long cv = cMap.get(m.optLong("user_character_id", 0));
                    Long wv = sMap.get(m.optLong("user_weapon_symbol_id", 0));
                    Long sv = sMap.get(m.optLong("user_soul_symbol_id", 0));
                    if (cv != null) totalSv += cv;
                    if (wv != null) totalSv += wv;
                    if (sv != null) totalSv += sv;
                }
            }
        }
        Long lawIm = imMap.get(p.optLong("law_idomag", 0));
        Long chaosIm = imMap.get(p.optLong("chaos_idomag", 0));
        long lawImSv = lawIm != null ? lawIm : 0;
        long chaosImSv = chaosIm != null ? chaosIm : 0;
        totalSv += lawImSv + chaosImSv;

        int rk = calcPartyRank(totalSv);
        p.put("law_idomag_strength_value", lawImSv);
        p.put("chaos_idomag_strength_value", chaosImSv);
        p.put("strength_value_list", new JSONArray().put(totalSv).put(totalSv).put(totalSv));
        p.put("party_rank_list", new JSONArray().put(rk).put(rk).put(rk));
    }

    private static JSONArray defaultPartyList(long firstCharId) throws JSONException {
        JSONArray parties = new JSONArray();
        for (int pnum = 1; pnum <= 5; pnum++) {
            JSONArray law = new JSONArray();
            JSONArray chaos = new JSONArray();
            for (int slot = 1; slot <= 4; slot++) {
                long uid = (pnum == 1 && slot == 1 && firstCharId != 0) ? firstCharId : 0;
                JSONObject ls = new JSONObject();
                ls.put("number", slot).put("user_character_id", uid).put("user_weapon_symbol_id", 0)
                        .put("user_soul_symbol_id", 0).put("is_sub", false).put("restore_info", JSONObject.NULL);
                law.put(ls);
                JSONObject cs = new JSONObject();
                cs.put("number", slot).put("user_character_id", 0).put("user_weapon_symbol_id", 0)
                        .put("user_soul_symbol_id", 0).put("is_sub", false).put("restore_info", JSONObject.NULL);
                chaos.put(cs);
            }
            JSONObject p = new JSONObject();
            p.put("party_number", pnum);
            p.put("party_name", "パーティ" + pnum);
            p.put("side_priority", 1);
            p.put("law", law);
            p.put("chaos", chaos);
            p.put("party_rank_list", new JSONArray("[1,1,1,1,1]"));
            p.put("strength_value_list", new JSONArray("[0,0,0,0,0]"));
            p.put("character_special_strength_value_list", new JSONArray());
            p.put("expected_rank_list", new JSONArray());
            p.put("ant_expected_rank_list", new JSONArray());
            p.put("law_idomag", 0);
            p.put("chaos_idomag", 0);
            p.put("law_idomag_strength_value", 0);
            p.put("chaos_idomag_strength_value", 0);
            parties.put(p);
        }
        return parties;
    }

    private static JSONObject coreResponse(JSONObject replace, JSONObject req, JSONObject update, JSONObject insert, JSONObject delete) throws JSONException {
        long now = nowSec();
        String resVer = (req != null && !req.isNull("res_ver") && req.optString("res_ver", "").length() > 0)
                ? req.optString("res_ver") : "2.13.0";
        JSONObject resp = new JSONObject();
        resp.put("result_code", "0");
        resp.put("control_code", 0);
        resp.put("title", new JSONArray());
        resp.put("text", new JSONArray());
        resp.put("option_messages", new JSONArray());
        resp.put("server_time", now);
        resp.put("retrans_key", uuidHex().substring(0, 16));
        resp.put("res_version", resVer);
        resp.put("notice_achievement", new JSONArray());
        resp.put("replace", replace != null ? replace : new JSONObject());
        if (delete != null) resp.put("delete", delete);
        if (insert != null) resp.put("insert", insert);
        if (update != null) resp.put("update", update);
        return resp;
    }

    private static JSONObject coreResponse(JSONObject replace, JSONObject req) throws JSONException {
        return coreResponse(replace, req, null, null, null);
    }

    private static void creditItems(JSONObject save, Map<Long, long[]> deltas, JSONArray updatedItems, JSONArray insertedItems) throws JSONException {
        JSONArray items = save.optJSONArray("item_list");
        if (items == null) {
            items = new JSONArray();
            save.put("item_list", items);
        }
        Map<Long, JSONObject> byId = new HashMap<Long, JSONObject>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            if (it != null) byId.put(it.optLong("item_id", 0), it);
        }
        for (Map.Entry<Long, long[]> e : deltas.entrySet()) {
            long iid = e.getKey();
            long cat = e.getValue()[0];
            long addNum = e.getValue()[1];
            if (addNum <= 0) continue;
            JSONObject existing = byId.get(iid);
            if (existing != null) {
                long next = existing.optLong("num", 0) + addNum;
                existing.put("num", next);
                updatedItems.put(existing);
                if (iid == 100000004L) save.put("money", next);
            } else {
                JSONObject newIt = new JSONObject();
                newIt.put("category", cat);
                newIt.put("item_id", iid);
                newIt.put("num", addNum);
                newIt.put("parameter", 0);
                newIt.put("drop_type", 0);
                items.put(newIt);
                byId.put(iid, newIt);
                insertedItems.put(newIt);
                if (iid == 100000004L) save.put("money", addNum);
            }
        }
    }

    private static JSONObject buildNoticePayload() throws JSONException {
        JSONObject p = new JSONObject();
        p.put("raid", new JSONObject("{\"event_id\":0,\"event_state\":0,\"end_date\":0,\"rescue_count\":0,\"flg_creator_result\":0,\"entrant_result_count\":0,\"flg_ranking_result\":0}"));
        p.put("granwars", new JSONObject("{\"period\":0,\"can_viewed_introduction_scenario\":false,\"can_viewed_ending_scenario\":false,\"is_entry_granwars\":false,\"period_schedule_list\":[]}"));
        p.put("rod", new JSONObject("{\"event_id\":0,\"event_state\":0,\"is_receiptable_reward\":false,\"season_battle_number\":0}"));
        p.put("ant", new JSONObject("{\"event_id\":0,\"event_state\":0,\"battle_stage\":0,\"end_date\":0,\"is_receiptable_reward\":false,\"is_sp\":false}"));
        p.put("idomag", new JSONObject("{\"is_food_shortage\":false,\"is_level_up\":false,\"is_special_ability_upgrade\":false}"));
        p.put("polling_interval", 60);
        p.put("boost_list", new JSONArray());
        p.put("banner_list", new JSONArray());
        p.put("global_menu_banner_list", new JSONArray());
        p.put("sidemenu", new JSONObject("{\"is_achievement_completed\":false,\"daily_acievement_progress\":0,\"daily_acievement_threshold\":0,\"can_receive_daily_achievement_allclear\":false,\"can_receive_present\":false}"));
        p.put("maintenance_service_list", new JSONArray());
        p.put("special_quest_list", new JSONArray());
        p.put("raid_battle_special", false);
        p.put("mutual_follow_profile_id_list", new JSONArray());
        p.put("event_symbol_list", new JSONArray());
        p.put("event_character_list", new JSONArray());
        p.put("is_update_open_box_gacha_set", false);
        p.put("gacha_decoration", JSONObject.NULL);
        p.put("gacha_decoration_id", 0);
        p.put("show_gacha_new_mark", false);
        p.put("shop_notice", false);
        p.put("is_update_idomag", false);
        p.put("board_mission_notice_list", new JSONArray());
        p.put("shop_decoration_id", 0);
        p.put("limited_gacha_list", new JSONArray());
        p.put("last_season_guild_mission_reward_exists", false);
        return p;
    }

    private static JSONObject makeCore(long cid, int elem, int hp, int atk, JSONArray skills) throws JSONException {
        JSONObject c = new JSONObject();
        c.put("character_id", cid);
        c.put("element", elem);
        c.put("hp", hp);
        c.put("max_hp", hp);
        c.put("attack", atk);
        c.put("defense", 500);
        c.put("elementPower", 100);
        c.put("agility", 400);
        c.put("elementGain", 1);
        c.put("initialElementAmount", 0);
        if (skills != null && skills.length() > 0) {
            c.put("skill_id_list", new JSONArray(skills.toString()));
        } else {
            c.put("skill_id_list", new JSONArray("[500001011,500001021,500001031,500001901]"));
        }
        c.put("g_line", 0);
        c.put("rare", false);
        c.put("optional_core", JSONObject.NULL);
        return c;
    }

    private static JSONObject emptyLend() throws JSONException {
        return new JSONObject("{\"user_character_id\":0,\"user_weapon_symbol_id\":0,\"user_soul_symbol_id\":0}");
    }

    private static JSONObject defaultIdomagRoom() throws JSONException {
        return new JSONObject("{\"slot\":{\"set_idomag_id_1\":0,\"set_idomag_id_2\":0,\"set_vip_idomag_id\":0},\"auto_growth_meter\":100,\"growth_meter_max\":100,\"boost_effect_time\":0}");
    }

    public JSONObject handleApi(String path, JSONObject req, String baseUrl) throws JSONException {
        if (req == null) req = new JSONObject();
        synchronized (saveLock) {
            return handleApiLocked(path, req, baseUrl);
        }
    }

    private JSONObject handleApiLocked(String path, JSONObject req, String baseUrl) throws JSONException {
        long now = nowSec();
        JSONObject save = saveData;

        if ("/api/app/init".equals(path)) {
            JSONObject r = new JSONObject();
            r.put("url", baseUrl);
            r.put("res_url", baseUrl + "/res");
            r.put("time_out", new JSONArray("[30,30,30]"));
            r.put("banner_time_out", new JSONArray("[15,15]"));
            r.put("asset_time_out", new JSONArray("[60,60]"));
            r.put("weburl_credit", baseUrl + "/web/credit");
            r.put("weburl_terms", baseUrl + "/web/terms");
            r.put("weburl_rights_expression", baseUrl + "/web/rights");
            r.put("weburl_inquiry", baseUrl + "/web/inquiry");
            r.put("weburl_id_registration", baseUrl + "/web/id_reg");
            r.put("weburl_forget_password", baseUrl + "/web/forget_pw");
            r.put("weburl_acquired_point", baseUrl + "/web/point");
            r.put("weburl_forget_segaid", baseUrl + "/web/forget_segaid");
            r.put("weburl_offcial_site", baseUrl + "/web/official");
            r.put("weburl_support", baseUrl + "/web/support");
            r.put("weburl_privacy_policy", baseUrl + "/web/privacy");
            r.put("weburl_transactions", baseUrl + "/web/transactions");
            r.put("weburl_home_notice_button", baseUrl + "/web/notice");
            r.put("weburl_refund", baseUrl + "/web/refund");
            r.put("weburl_service_end_notice", baseUrl + "/web/notice");
            r.put("server_revision", "2.13.0-offline");
            r.put("table_revision", "2.13.0");
            r.put("asset_revision", "2.13.0");
            r.put("env_verification", false);
            r.put("maintenance_service_list", new JSONArray());
            r.put("terms_version", 1);
            r.put("evaluation_url", baseUrl + "/web/eval");
            r.put("wiki_url", baseUrl + "/web/wiki");
            r.put("store_url", baseUrl + "/web/store");
            r.put("ant_box_gacha_detail", baseUrl + "/web/gacha");
            r.put("service_end", false);
            return coreResponse(r, req);
        }

        if ("/api/app/getsessionid".equals(path)) {
            String sid = uuidHex();
            save.put("session_id", sid);
            persistSaveLocked();
            return coreResponse(new JSONObject().put("session_id", sid), req);
        }

        if ("/api/user/prelogin".equals(path)) {
            String skey = uuidHex();
            save.put("session_key", skey);
            persistSaveLocked();
            return coreResponse(new JSONObject().put("session_key", skey), req);
        }

        if ("/api/user/create".equals(path)) {
            String tok = uuidHex();
            save.put("token_key", tok);
            if (save.optLong("profile_id", 0) <= 0) {
                save.put("profile_id", 100000000L + rng.nextInt(899999999));
            }
            if (req.has("uuid") && !req.isNull("uuid") && req.optString("uuid").length() > 0) save.put("uuid", req.optString("uuid"));
            if (req.has("name") && !req.isNull("name") && req.optString("name").length() > 0) save.put("name", req.optString("name"));
            if (req.optInt("month", 0) > 0) save.put("birth_month", req.optInt("month"));
            if (req.optInt("day", 0) > 0) save.put("birth_day", req.optInt("day"));
            int gender = save.optInt("gender", 1);
            if (req.has("gender") && !req.isNull("gender")) {
                gender = req.optInt("gender", 1);
                save.put("gender", gender);
            }
            // Bind official protagonist unit (EP2_Hero=10010000 Male / EP2_Heroine=10010100 Female) + Yuri
            JSONObject heroObj = swapOrEnsureProtagonist(save, gender, now);
            long heroUid = heroObj.optLong("id", 1001L);
            save.put("avator_character_id", heroUid);
            long yuriUid = ensureOwnedCharacter(save, 10000100L, 1, 4, 1, now, null, null, null);
            if (save.optLong("first_favorite_user_character_id", 0) <= 0) {
                save.put("first_favorite_user_character_id", heroUid);
            }
            ensureStarterParty(save, new long[]{heroUid, yuriUid}, new long[]{heroUid});
            persistSaveLocked();
            JSONObject r = new JSONObject();
            r.put("token_key", tok);
            r.put("firebase_user", "offline_user@idola.local");
            r.put("firebase_passward", "offline_password_1234");
            return coreResponse(r, req);
        }

        if ("/api/user/login".equals(path)) {
            JSONObject ud = new JSONObject();
            ud.put("profile_id", save.optLong("profile_id", 100000001));
            ud.put("name", save.optString("name", "イドラ"));
            ud.put("rank", save.optInt("rank", 50));
            ud.put("birth_month", save.optInt("birth_month", 1));
            ud.put("birth_day", save.optInt("birth_day", 1));
            ud.put("exp", save.optLong("exp", 0));
            ud.put("sum_exp", save.optLong("sum_exp", 100000));
            ud.put("stamina", save.optInt("stamina", 100));
            ud.put("stamina_last_change_time", now);
            ud.put("raid_stamina", save.optInt("raid_stamina", 5));
            ud.put("raid_stamina_last_change_time", now);
            ud.put("ant_stamina", save.optInt("ant_stamina", 5));
            ud.put("ant_recovery_count", save.optInt("ant_recovery_count", 0));
            ud.put("avator_character_id", save.optLong("avator_character_id", 100001));
            ud.put("first_favorite_user_character_id", save.optLong("first_favorite_user_character_id", 1001));
            ud.put("second_favorite_user_character_id", save.optLong("second_favorite_user_character_id", 1002));
            ud.put("profile_comment", save.optString("profile_comment", ""));
            ud.put("character_box_expansion_purchase_count", save.optInt("character_box_expansion_purchase_count", 160));
            ud.put("symbol_box_expansion_purchase_count", save.optInt("symbol_box_expansion_purchase_count", 100));
            ud.put("idomag_box_expansion_purchase_count", save.optInt("idomag_box_expansion_purchase_count", 20));

            JSONObject up = new JSONObject();
            up.put("profile_id", save.optLong("profile_id", 100000001));
            up.put("name", save.optString("name", "イドラ"));
            up.put("birth_month", save.optInt("birth_month", 1));
            up.put("birth_day", save.optInt("birth_day", 1));
            up.put("gender", save.optInt("gender", 1));
            up.put("element", save.optInt("element", 1));
            up.put("rank", save.optInt("rank", 50));
            up.put("avator_character_id", save.optLong("avator_character_id", 100001));
            up.put("first_favorite_user_character_id", save.optLong("first_favorite_user_character_id", 1001));
            up.put("second_favorite_user_character_id", save.optLong("second_favorite_user_character_id", 1002));
            up.put("profile_comment", save.optString("profile_comment", ""));
            up.put("last_login_at", now);
            up.put("follow_count", 0);
            up.put("follower_count", 0);
            up.put("participating_guild_list", new JSONArray());

            JSONArray chars = save.optJSONArray("char_list");
            if (chars == null) chars = new JSONArray();
            long firstUid = (chars.length() > 0 && chars.optJSONObject(0) != null) ? chars.optJSONObject(0).optLong("id", 0) : 0;
            JSONArray parties = save.optJSONArray("party_list");
            if (parties == null || parties.length() == 0) parties = defaultPartyList(firstUid);

            JSONArray idolaSets = save.optJSONArray("idola_create_set_list");
            if (idolaSets == null || idolaSets.length() == 0) {
                idolaSets = new JSONArray();
                for (int idx = 1; idx <= 5; idx++) {
                    JSONObject iset = new JSONObject();
                    iset.put("create_set_number", idx);
                    iset.put("name", "イドラ編成" + idx);
                    iset.put("side_priority", 1);
                    iset.put("law_character_id_list", new JSONArray().put(firstUid).put(0).put(0).put(0));
                    iset.put("chaos_character_id_list", new JSONArray("[0,0,0,0]"));
                    idolaSets.put(iset);
                }
            }

            JSONObject lendSet = save.optJSONObject("lend_character_set");
            if (lendSet == null) {
                lendSet = new JSONObject();
                lendSet.put("fire", emptyLend()).put("water", emptyLend()).put("air", emptyLend()).put("earth", emptyLend());
                lendSet.put("all", new JSONObject().put("user_character_id", firstUid).put("user_weapon_symbol_id", 0).put("user_soul_symbol_id", 0));
            }

            JSONObject r = new JSONObject();
            r.put("user_data", ud);
            r.put("user_profile", up);
            r.put("char_list", chars);
            r.put("party_list", parties);
            r.put("idola_create_set_list", idolaSets);
            r.put("symbol_list", optArray(save, "symbol_list"));
            r.put("item_list", optArray(save, "item_list"));
            r.put("quest_list", effectiveQuestList(save));
            r.put("lend_character_set", lendSet);
            r.put("character_base_list", optArray(save, "character_base_list"));
            r.put("last_play_quest_id_list", new JSONArray());
            r.put("release_id_list", optArray(save, "release_id_list"));
            r.put("clear_chapter_id_list", effectiveClearChapters(save));
            r.put("read_scenario_id_list", effectiveReadScenarios(save));
            r.put("lend_result_list", new JSONArray());
            r.put("login_bonus_list", new JSONArray());
            r.put("get_present_list", new JSONArray());
            r.put("known_character_id_list", effectiveKnownChars(save));
            r.put("known_symbol_id_list", effectiveKnownSymbols(save));
            r.put("idomag_list", optArray(save, "idomag_list"));
            r.put("idomag_tutorial_progress_key", 100);
            r.put("bond_reward_list", new JSONArray());
            r.put("push_notice_data", new JSONObject("{\"stamina_notice_flg\":false,\"raid_stamina_notice_flg\":false,\"raid_event_notice_flg\":false,\"granwars_notice_flg\":false,\"operation_notice_flg\":false,\"ant_notice_flg\":false,\"idomag_notice_flg\":false,\"rod_battlestart_notice_flg\":false}"));
            r.put("vip_days", 0);
            r.put("show_sd_pass_dialog", false);
            r.put("vip_type", 0);
            r.put("pnote_app_id", "");
            r.put("pnote_secret_key", "");
            r.put("symbol_transfer_count", new JSONArray());
            r.put("resume_battle", false);
            r.put("suspend_battle", false);
            r.put("is_set_firebase_uuid", true);
            r.put("stamp_id_list", new JSONArray());
            r.put("tutorial_progress_key", save.optLong("tutorial_progress_key", 999999L));
            r.put("tutorial_progress_key2", save.optLong("tutorial_progress_key2", 999999L));
            r.put("check_chapter_id_list", optArray(save, "check_chapter_id_list"));
            r.put("is_shop_age_authentication", true);
            r.put("ant_tutorial_progress_key", save.optInt("ant_tutorial_progress_key", 999));
            r.put("character_promotion_list", new JSONArray());
            r.put("event_character_list", new JSONArray());
            r.put("newly_added_release_id_list", new JSONArray());
            r.put("adjust_id", 0);
            r.put("newly_added_level_release_id_list", new JSONArray());
            r.put("using_party_number_quest", save.optInt("using_party_number_quest", 1));
            r.put("using_party_number_raid", save.optInt("using_party_number_raid", 1));
            r.put("using_party_number_ant", save.optInt("using_party_number_ant", 1));
            r.put("using_party_number_rod_attack", 1);
            r.put("using_party_number_rod_defence", 1);
            return coreResponse(r, req);
        }

        if ("/api/home/getnow".equals(path)) {
            return coreResponse(new JSONObject().put("now", now), req);
        }

        if ("/api/home/notice".equals(path)) {
            JSONObject p = buildNoticePayload();
            p.put("timebonus_schedule", new JSONArray());
            p.put("timebonus_use_count", 0);
            p.put("first_notice_list", new JSONArray());
            p.put("guild_mission_reward_exists", false);
            p.put("review_request", false);
            return coreResponse(p, req);
        }

        if ("/api/home/polling".equals(path)) {
            return coreResponse(buildNoticePayload(), req, new JSONObject(), null, null);
        }

        if ("/api/user/unusedassetlist".equals(path)) {
            return coreResponse(new JSONObject().put("assetbundle_name_list", new JSONArray()).put("texture_name_list", new JSONArray()), req);
        }

        if ("/api/tutorial/progress".equals(path)) {
            long phaseId = req.optLong("progress_id", req.optLong("progress_key", 0));
            long k1 = save.optLong("tutorial_progress_key", 0L);
            long k2 = save.optLong("tutorial_progress_key2", 0L);
            JSONObject phaseBits = questMaster != null ? questMaster.optJSONObject("tutorial_phase_bits") : null;
            int bitIdx = -1;
            if (phaseBits != null && phaseBits.has(String.valueOf(phaseId))) {
                bitIdx = phaseBits.optInt(String.valueOf(phaseId), -1);
            } else if (phaseId >= 0 && phaseId < 128) {
                bitIdx = (int) phaseId;
            }
            if (bitIdx >= 0 && bitIdx < 64) {
                k1 = k1 | (1L << bitIdx);
            } else if (bitIdx >= 64 && bitIdx < 128) {
                k2 = k2 | (1L << (bitIdx - 64));
            }
            save.put("tutorial_progress_key", k1);
            save.put("tutorial_progress_key2", k2);
            persistSaveLocked();
            JSONObject rep = new JSONObject()
                    .put("tutorial_progress_key", k1)
                    .put("tutorial_progress_key2", k2);
            return coreResponse(rep, req, null, new JSONObject().put("release_id_list", new JSONArray()), null);
        }

        if ("/api/gacha/tutorialep2dischargelist".equals(path)) {
            // Official 3 starter 5-star heroes: Rosalinde (Fire), Stella (Water), Jasper (Wind)
            JSONArray list = new JSONArray();
            list.put(makeStarterPreviewChar(90001L, 10000701L, 1, 5, now));
            list.put(makeStarterPreviewChar(90002L, 10000201L, 2, 5, now));
            list.put(makeStarterPreviewChar(90003L, 10001802L, 3, 5, now));
            return coreResponse(new JSONObject().put("character_list", list), req);
        }

        if ("/api/gacha/tutorialep2".equals(path) || "/api/gacha/tutorial".equals(path)) {
            long charId = req.optLong("specify_discharge_id", 0);
            if (charId == 0) charId = 10000201L;
            int elem = (charId == 10000701L) ? 1 : (charId == 10001802L ? 3 : 2);
            JSONArray addedChars = new JSONArray();
            JSONArray addedBases = new JSONArray();
            JSONArray addedKnown = new JSONArray();
            JSONArray gachaRes = new JSONArray();

            // 1. Player's chosen 5-star starter hero (Stella / Rosalinde / Jasper)
            long chosenUid = ensureOwnedCharacter(save, charId, elem, 5, 1, now, addedChars, addedBases, addedKnown);
            gachaRes.put(new JSONObject()
                    .put("category", 21).put("user_character_id", chosenUid)
                    .put("character_weapon_symbol_id", 0).put("character_soul_symbol_id", 0)
                    .put("user_symbol_id", 0).put("idomag_id", 0).put("item_id", 0)
                    .put("num", 1).put("is_prize", true).put("production_type", 2));

            // 2. Official EP2 tutorial 10-pull companions: balanced Law (...01) + Chaos (...02) units
            //    so TutorialGachaSceneScript.AutomaticTeamFormation builds BOTH Law AND Chaos squads
            //    and VR Battle 2's Reverse Rush button lights up and switches teams cleanly!
            long[][] companions = new long[][] {
                {10000901L, 4L, 4L}, // Law 4* (Earth)
                {10001002L, 1L, 4L}, // Chaos 4* (Fire)
                {10001101L, 2L, 4L}, // Law 4* (Water)
                {10001502L, 4L, 4L}, // Chaos 4* (Earth)
                {10001401L, 3L, 4L}, // Law 4* (Wind)
                {10001702L, 2L, 4L}, // Chaos 4* (Water)
                {10000601L, 3L, 3L}, // Law 3* (Wind)
                {10000802L, 2L, 3L}, // Chaos 3* (Water)
                {10001302L, 2L, 3L}  // Chaos 3* (Water)
            };
            List<Long> lawUids = new ArrayList<Long>();
            List<Long> chaosUids = new ArrayList<Long>();
            if (charId % 100L == 2L) chaosUids.add(chosenUid);
            else lawUids.add(chosenUid);

            for (long[] comp : companions) {
                long ccid = comp[0];
                int celem = (int) comp[1];
                int crar = (int) comp[2];
                long cuid = ensureOwnedCharacter(save, ccid, celem, crar, 1, now, addedChars, addedBases, addedKnown);
                if (ccid % 100L == 2L) chaosUids.add(cuid);
                else lawUids.add(cuid);
                gachaRes.put(new JSONObject()
                        .put("category", 21).put("user_character_id", cuid)
                        .put("character_weapon_symbol_id", 0).put("character_soul_symbol_id", 0)
                        .put("user_symbol_id", 0).put("idomag_id", 0).put("item_id", 0)
                        .put("num", 1).put("is_prize", false).put("production_type", crar >= 4 ? 1 : 0));
            }

            // Set chosen 5-star starter as Home favorite & populate Party 1 Law + Chaos squads!
            save.put("first_favorite_user_character_id", chosenUid);
            JSONObject heroObj = swapOrEnsureProtagonist(save, save.optInt("gender", 1), now);
            long heroUid = heroObj.optLong("id", 0L);
            if (charId % 100L == 2L) lawUids.add(0, heroUid);
            else chaosUids.add(0, heroUid);
            long[] lawArr = new long[Math.min(4, lawUids.size())];
            for (int i = 0; i < lawArr.length; i++) lawArr[i] = lawUids.get(i);
            long[] chaosArr = new long[Math.min(4, chaosUids.size())];
            for (int i = 0; i < chaosArr.length; i++) chaosArr[i] = chaosUids.get(i);
            ensureStarterParty(save, lawArr, chaosArr);
            persistSaveLocked();

            if ("/api/gacha/tutorialep2".equals(path)) {
                JSONObject r = new JSONObject().put("gacha_result_list", gachaRes)
                        .put("type_production", 3).put("type_book", 2).put("type_book_color", 3);
                JSONObject ins = new JSONObject()
                        .put("character_list", addedChars)
                        .put("character_base_list", addedBases)
                        .put("symbol_list", new JSONArray())
                        .put("known_character_id_list", addedKnown)
                        .put("known_symbol_id_list", new JSONArray());
                JSONObject up = buildUserProfileObj(save, now);
                JSONObject upd = new JSONObject()
                        .put("character_list", new JSONArray())
                        .put("character_base_list", new JSONArray())
                        .put("user_profile", up);
                return coreResponse(r, req, upd, ins, null);
            } else {
                JSONObject r = new JSONObject().put("gacha_result_list", gachaRes)
                        .put("character_list", addedChars)
                        .put("symbol_list", new JSONArray())
                        .put("type_production", 3).put("type_book", 2).put("type_book_color", 3);
                return coreResponse(r, req);
            }
        }

        if ("/api/gacha/catalog".equals(path)) {
            long endTs = now + 86400L * 365L * 5L;
            JSONArray gachaList = new JSONArray();
            for (int i = 0; i < gachaBanners.length(); i++) {
                JSONObject b = gachaBanners.optJSONObject(i);
                if (b == null) continue;
                long schedId = b.optLong("schedule_id", 0);
                long gid = b.optLong("gacha_id", 0);
                JSONArray rawBtns = b.optJSONArray("buttons");
                if (rawBtns == null || rawBtns.length() == 0) {
                    rawBtns = new JSONArray("[{\"id_suffix\":1,\"name\":\"1回引く\",\"total_count\":1,\"ticket_id\":600000300,\"ticket_cost\":1,\"ticket_bulk_consume\":false,\"cost_type\":1,\"cost\":300},{\"id_suffix\":2,\"name\":\"10回引く\",\"total_count\":10,\"ticket_id\":600000301,\"ticket_cost\":1,\"ticket_bulk_consume\":false,\"cost_type\":1,\"cost\":3000}]");
                }
                JSONArray btnList = new JSONArray();
                for (int j = 0; j < rawBtns.length(); j++) {
                    JSONObject rb = rawBtns.optJSONObject(j);
                    if (rb == null) continue;
                    JSONObject btn = new JSONObject();
                    btn.put("gacha_button_id", gid * 10L + rb.optLong("id_suffix", 1));
                    btn.put("ticket_id", rb.optLong("ticket_id", 0));
                    btn.put("ticket_cost", rb.optInt("ticket_cost", 0));
                    btn.put("ticket_bulk_consume", rb.optBoolean("ticket_bulk_consume", false));
                    btn.put("cost_type", rb.optInt("cost_type", 1));
                    btn.put("cost", rb.optInt("cost", 300));
                    btn.put("name", rb.optString("name", "1回引く"));
                    btn.put("discount", false);
                    btn.put("ratio_list", new JSONArray());
                    btn.put("onechance_ratio_list", new JSONArray());
                    btn.put("specify_discharge_character_list", new JSONArray());
                    btn.put("specify_discharge_symbol_list", new JSONArray());
                    btn.put("total_count", rb.optInt("total_count", 1));
                    btn.put("bonus_left", 0);
                    btn.put("bonus_disp_position", 0);
                    btn.put("bonus_resource_name", "");
                    btnList.put(btn);
                }
                JSONObject entry = new JSONObject();
                entry.put("schedule_id", schedId);
                entry.put("stepup_set_id", 0);
                entry.put("end_date", endTs);
                entry.put("priority", b.optInt("priority", 1));
                entry.put("gacha_id", gid);
                entry.put("name", b.optString("name", ""));
                entry.put("stepMessage", "");
                entry.put("step", 0);
                entry.put("round_count", 0);
                entry.put("box_set_no", 0);
                entry.put("is_get_pickup_item", false);
                entry.put("is_onechance", false);
                entry.put("is_limited_gacha", false);
                entry.put("characterIntroductionUrl", "");
                entry.put("featured_prize", 0);
                entry.put("button_list", btnList);
                entry.put("step_info", new JSONObject("{\"step_dict\":{},\"button_dict\":{}}"));
                entry.put("box_prize_list", new JSONArray());
                entry.put("introduction_list", new JSONArray());
                entry.put("specify_ranking_display_start_time", 0);
                entry.put("specify_ranking_list", new JSONArray());
                gachaList.put(entry);
            }
            JSONObject r = new JSONObject();
            r.put("gacha_list", gachaList);
            r.put("new_open_box_set_no", 0);
            r.put("gacha_onechance", new JSONObject("{\"num\":0,\"ended_at\":0}"));
            return coreResponse(r, req,
                    new JSONObject().put("item_list", new JSONArray()),
                    new JSONObject().put("item_list", new JSONArray()), null);
        }

        if ("/api/gacha/execute".equals(path)) {
            return handleGachaExecute(req, save, now);
        }

        if ("/api/gacha/history".equals(path)) {
            JSONArray hist = optArray(save, "gacha_history");
            return coreResponse(new JSONObject().put("history_count", hist.length()).put("history_list", hist), req);
        }

        if ("/api/shop/expansionlist".equals(path)) {
            JSONObject expBought = save.optJSONObject("shop_expansion_counts");
            if (expBought == null) expBought = new JSONObject();
            JSONArray list = new JSONArray();
            list.put(new JSONObject().put("shop_id", 40000001).put("num", expBought.optInt("40000001", 0)));
            list.put(new JSONObject().put("shop_id", 40000002).put("num", expBought.optInt("40000002", 0)));
            return coreResponse(new JSONObject().put("expansion_list", list), req);
        }

        if ("/api/shop/expansion".equals(path)) {
            int shopId = req.optInt("shop_id", 0);
            JSONObject expBought = save.optJSONObject("shop_expansion_counts");
            if (expBought == null) { expBought = new JSONObject(); save.put("shop_expansion_counts", expBought); }
            int newNum = expBought.optInt(String.valueOf(shopId), 0) + 1;
            expBought.put(String.valueOf(shopId), newNum);
            int charExp = save.optInt("character_box_expansion_purchase_count", 160);
            int symExp = save.optInt("symbol_box_expansion_purchase_count", 100);
            int idoExp = save.optInt("idomag_box_expansion_purchase_count", 20);
            if (shopId == 40000001) charExp++;
            else if (shopId == 40000002) symExp++;
            else idoExp++;
            save.put("character_box_expansion_purchase_count", charExp);
            save.put("symbol_box_expansion_purchase_count", symExp);
            save.put("idomag_box_expansion_purchase_count", idoExp);
            persistSaveLocked();
            JSONObject upd = new JSONObject()
                    .put("character_box_expansion", charExp)
                    .put("symbol_box_expansion", symExp)
                    .put("idomag_box_expansion", idoExp)
                    .put("item_list", new JSONArray());
            return coreResponse(new JSONObject().put("expansion", new JSONObject().put("shop_id", shopId).put("num", newNum)), req, upd, null, null);
        }

        if ("/api/shop/exchangelist".equals(path)) {
            JSONObject purchased = save.optJSONObject("shop_purchased_counts");
            if (purchased == null) purchased = new JSONObject();
            JSONObject rawDict = shopData.optJSONObject("exchange_shop_list") != null
                    ? shopData.optJSONObject("exchange_shop_list").optJSONObject("shop_dict") : null;
            JSONObject outDict = new JSONObject();
            if (rawDict != null) {
                Iterator<String> it = rawDict.keys();
                while (it.hasNext()) {
                    String ck = it.next();
                    JSONArray entries = rawDict.optJSONArray(ck);
                    JSONArray outArr = new JSONArray();
                    if (entries != null) {
                        for (int i = 0; i < entries.length(); i++) {
                            JSONObject e = entries.optJSONObject(i);
                            if (e == null) continue;
                            long sid = e.optLong("shop_id", 0);
                            outArr.put(new JSONObject().put("shop_id", sid).put("num", purchased.optInt(String.valueOf(sid), 0)));
                        }
                    }
                    outDict.put(ck, outArr);
                }
            }
            JSONArray outEv = new JSONArray();
            JSONArray rawEv = shopData.optJSONArray("event_exchange_list");
            if (rawEv != null) {
                for (int i = 0; i < rawEv.length(); i++) {
                    JSONObject ev = rawEv.optJSONObject(i);
                    if (ev == null) continue;
                    JSONArray sList = new JSONArray();
                    JSONArray rawSl = ev.optJSONArray("shop_list");
                    if (rawSl != null) {
                        for (int j = 0; j < rawSl.length(); j++) {
                            JSONObject e = rawSl.optJSONObject(j);
                            if (e == null) continue;
                            long sid = e.optLong("shop_id", 0);
                            sList.put(new JSONObject().put("shop_id", sid).put("num", purchased.optInt(String.valueOf(sid), 0)));
                        }
                    }
                    outEv.put(new JSONObject().put("event_id", ev.optLong("event_id", 0))
                            .put("end_unixtime", ev.optLong("end_unixtime", 0)).put("shop_list", sList));
                }
            }
            JSONObject r = new JSONObject();
            r.put("event_exchange_list", outEv);
            r.put("exchange_shop_list", new JSONObject().put("shop_dict", outDict));
            r.put("next_reset_time", now + 86400L * 30L);
            return coreResponse(r, req);
        }

        if ("/api/shop/symbol".equals(path)) {
            JSONObject purchased = save.optJSONObject("shop_purchased_counts");
            if (purchased == null) purchased = new JSONObject();
            JSONArray sList = new JSONArray();
            JSONArray rawSl = shopData.optJSONArray("symbol_shop_list");
            if (rawSl != null) {
                for (int i = 0; i < rawSl.length(); i++) {
                    JSONObject e = rawSl.optJSONObject(i);
                    if (e == null) continue;
                    long sid = e.optLong("shop_id", 0);
                    sList.put(new JSONObject().put("shop_id", sid).put("num", purchased.optInt(String.valueOf(sid), 0)));
                }
            }
            return coreResponse(new JSONObject().put("symbol_shop_list", sList), req);
        }

        if ("/api/shop/exchange".equals(path) || "/api/shop/buysymbol".equals(path)) {
            long shopId = req.optLong("shop_id", 0);
            int buyNum = Math.max(1, req.optInt("num", 1));
            JSONObject purchased = save.optJSONObject("shop_purchased_counts");
            if (purchased == null) { purchased = new JSONObject(); save.put("shop_purchased_counts", purchased); }
            int newCnt = purchased.optInt(String.valueOf(shopId), 0) + buyNum;
            purchased.put(String.valueOf(shopId), newCnt);
            JSONObject catalog = shopData.optJSONObject("catalog");
            JSONObject catEntry = catalog != null ? catalog.optJSONObject(String.valueOf(shopId)) : null;
            long rewardIid = catEntry != null ? catEntry.optLong("item_id", 100000002L) : 100000002L;
            long rewardNum = (catEntry != null ? catEntry.optLong("get_num", 1) : 1) * buyNum;
            long rewardCat = rewardIid >= 100000000L ? rewardIid / 100000000L : 6L;
            JSONObject exItem = new JSONObject().put("category", rewardCat).put("item_id", rewardIid)
                    .put("num", rewardNum).put("parameter", 0).put("drop_type", 0);
            persistSaveLocked();
            if ("/api/shop/buysymbol".equals(path)) {
                return coreResponse(
                        new JSONObject().put("symbol_shop", new JSONObject().put("shop_id", shopId).put("num", newCnt)),
                        req, new JSONObject().put("item_list", new JSONArray()),
                        new JSONObject().put("item_list", new JSONArray()), null);
            }
            JSONObject r = new JSONObject()
                    .put("exchange", new JSONObject().put("shop_id", shopId).put("num", newCnt))
                    .put("release_exchange_list", new JSONArray())
                    .put("exchange_item", exItem);
            JSONObject ins = new JSONObject()
                    .put("item_list", new JSONArray()).put("symbol_list", new JSONArray())
                    .put("character_list", new JSONArray()).put("character_base_list", new JSONArray())
                    .put("known_character_id_list", new JSONArray()).put("known_symbol_id_list", new JSONArray())
                    .put("stamp_id_list", new JSONArray()).put("idomag_list", new JSONArray());
            JSONObject upd = new JSONObject()
                    .put("item_list", new JSONArray()).put("character_list", new JSONArray())
                    .put("character_base_list", new JSONArray());
            return coreResponse(r, req, upd, ins, null);
        }

        if ("/api/quest/getlist".equals(path)) {
            JSONArray cbaseIds = new JSONArray();
            JSONArray cbl = save.optJSONArray("character_base_list");
            if (cbl != null) {
                for (int i = 0; i < cbl.length(); i++) {
                    JSONObject cb = cbl.optJSONObject(i);
                    if (cb != null && cb.optLong("character_base_id", 0) > 0) {
                        cbaseIds.put(cb.optLong("character_base_id"));
                    }
                }
            }
            JSONObject r = new JSONObject();
            r.put("quest_list", effectiveQuestList(save));
            r.put("special_quest_list", optArray(specialQuests, "active_special_quests"));
            r.put("banner_list", new JSONArray());
            r.put("biography_quest_character_base_id_list", cbaseIds);
            r.put("biography_quest_shortcut_character_base_id", 0);
            r.put("tower_info_list", new JSONArray());
            return coreResponse(r, req, null, new JSONObject().put("release_id_list", new JSONArray()), null);
        }

        if ("/api/quest/supportlist".equals(path)) {
            return handleQuestSupportList(req, save, now);
        }

        if ("/api/quest/start".equals(path) || "/api/quest/restart".equals(path)) {
            return handleQuestStart(req, save, now);
        }

        if ("/api/quest/idolastart".equals(path) || "/api/quest/idolarestart".equals(path)) {
            return handleQuestIdolaStart(req, save, now);
        }

        if ("/api/quest/finish".equals(path)) {
            return handleQuestFinish(req, save, now);
        }

        if ("/api/quest/retire".equals(path)) {
            activeQuestBattleId = 0L;
            activeQuestId = 0L;
            return coreResponse(new JSONObject(), req,
                    new JSONObject().put("quest_info", JSONObject.NULL).put("battle_id", 0),
                    new JSONObject().put("quest_event_id_list", new JSONArray()), null);
        }

        if ("/api/quest/specialquesthistory".equals(path)) {
            return coreResponse(new JSONObject().put("special_quest_list", optArray(specialQuests, "history_special_quests")), req);
        }

        if ("/api/quest/readspecialscenario".equals(path)) {
            return coreResponse(new JSONObject(), req);
        }

        if ("/api/quest/read".equals(path)) {
            return handleQuestRead(req, save, now);
        }

        if ("/api/quest/checkchapter".equals(path)) {
            long chapId = req.optLong("chapter_id", 0L);
            if (chapId > 0L) {
                addUniqueLong(save, "check_chapter_id_list", chapId, null);
                persistSaveLocked();
            }
            return coreResponse(new JSONObject(), req);
        }

        if ("/api/user/favoriteidolacreateset".equals(path)) {
            JSONArray sets = save.optJSONArray("idola_create_set_list");
            if (sets == null) { sets = new JSONArray(); save.put("idola_create_set_list", sets); }
            int setNo = req.optInt("create_set_number", 1);
            JSONObject newSet = new JSONObject();
            newSet.put("create_set_number", setNo);
            newSet.put("name", req.optString("name", "").length() > 0 ? req.optString("name") : ("イドラ編成" + setNo));
            newSet.put("side_priority", req.optInt("side_priority", 1));
            newSet.put("law_character_id_list", toLongArray(req.optJSONArray("law_character_id_list"), "[0,0,0,0]"));
            newSet.put("chaos_character_id_list", toLongArray(req.optJSONArray("chaos_character_id_list"), "[0,0,0,0]"));
            boolean replaced = false;
            for (int i = 0; i < sets.length(); i++) {
                JSONObject s = sets.optJSONObject(i);
                if (s != null && s.optInt("create_set_number", -1) == setNo) {
                    sets.put(i, newSet);
                    replaced = true;
                    break;
                }
            }
            if (!replaced) sets.put(newSet);
            persistSaveLocked();
            return coreResponse(new JSONObject(), req, new JSONObject().put("update_set_info", newSet), null, null);
        }

        if ("/api/idomag/getroominfo".equals(path) || "/api/idomag/updateinfo".equals(path)) {
            JSONObject room = save.optJSONObject("idomag_room");
            if (room == null) room = defaultIdomagRoom();
            if ("/api/idomag/getroominfo".equals(path)) {
                return coreResponse(
                        new JSONObject().put("idomag_room", room).put("growth_result_list", new JSONArray()).put("idomag_progress_id", 100),
                        req, new JSONObject().put("update_idomag_list", new JSONArray()).put("party_list", new JSONArray()), null, null);
            }
            return coreResponse(
                    new JSONObject().put("growth_result_list", new JSONArray()).put("vip_update", false),
                    req, new JSONObject().put("update_idomag_list", new JSONArray()).put("update_idomag_room", room).put("party_list", new JSONArray()), null, null);
        }

        if ("/api/idomag/setidomagslot".equals(path)) {
            JSONObject room = save.optJSONObject("idomag_room");
            if (room == null) { room = defaultIdomagRoom(); save.put("idomag_room", room); }
            JSONObject slot = room.optJSONObject("slot");
            if (slot == null) { slot = new JSONObject(); room.put("slot", slot); }
            String[] keys = {"set_idomag_id_1", "set_idomag_id_2", "set_vip_idomag_id"};
            for (String k : keys) {
                if (req.has(k) && !req.isNull(k)) slot.put(k, req.optLong(k));
            }
            JSONObject sd = req.optJSONObject("slot_data");
            if (sd == null) sd = req.optJSONObject("slot");
            if (sd != null) {
                Iterator<String> it = sd.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    slot.put(k, sd.get(k));
                }
            }
            persistSaveLocked();
            return coreResponse(
                    new JSONObject().put("idomag_progress_id", 100).put("vip_update", false).put("growth_result_list", new JSONArray()),
                    req, new JSONObject().put("update_idomag_room", room).put("update_idomag_list", new JSONArray()).put("party_list", new JSONArray()), null, null);
        }

        if ("/api/idomag/setidomagname".equals(path) || "/api/idomag/allocateskillpoint".equals(path)
                || "/api/idomag/resetskillpoint".equals(path) || "/api/idomag/setability".equals(path)
                || "/api/idomag/levellimitup".equals(path) || "/api/idomag/alreadyreadability".equals(path)) {
            long imId = req.optLong("idomag_id", 0);
            JSONArray idomags = optArray(save, "idomag_list");
            JSONObject target = null;
            for (int i = 0; i < idomags.length(); i++) {
                JSONObject x = idomags.optJSONObject(i);
                if (x != null && x.optLong("idomag_id", -1) == imId) { target = x; break; }
            }
            if (target != null) {
                if ("/api/idomag/setidomagname".equals(path) && req.has("name")) {
                    target.put("name", req.optString("name"));
                } else if ("/api/idomag/allocateskillpoint".equals(path)) {
                    String[] pks = {"attack_point", "defense_point", "agility_point", "special_point"};
                    for (String k : pks) if (req.has(k) && !req.isNull(k)) target.put(k, req.optInt(k));
                } else if ("/api/idomag/resetskillpoint".equals(path)) {
                    target.put("attack_point", 0).put("defense_point", 0).put("agility_point", 0).put("special_point", 0);
                } else if ("/api/idomag/setability".equals(path)) {
                    if (req.has("equip_ability_list") && !req.isNull("equip_ability_list")) target.put("equip_ability_list", req.get("equip_ability_list"));
                    if (req.has("equip_ability_kit_list") && !req.isNull("equip_ability_kit_list")) target.put("equip_ability_kit_list", req.get("equip_ability_kit_list"));
                } else if ("/api/idomag/levellimitup".equals(path)) {
                    target.put("level_limit", Math.min(100, target.optInt("level_limit", 80) + 10));
                }
                save.put("idomag_list", idomags);
                persistSaveLocked();
                JSONObject upd = new JSONObject().put("update_idomag", target).put("party_list", new JSONArray());
                if ("/api/idomag/levellimitup".equals(path)) upd.put("item_list", new JSONArray());
                return coreResponse(new JSONObject(), req, upd, null, null);
            }
            return coreResponse(new JSONObject(), req);
        }

        if ("/api/idomag/usegrowthmeteritem".equals(path)) {
            JSONObject room = save.optJSONObject("idomag_room");
            if (room == null) { room = defaultIdomagRoom(); save.put("idomag_room", room); }
            room.put("auto_growth_meter", room.optInt("growth_meter_max", 100));
            persistSaveLocked();
            return coreResponse(
                    new JSONObject().put("idomag_progress_id", 100).put("vip_update", false).put("growth_result_list", new JSONArray()),
                    req, new JSONObject().put("idomag_room", room).put("item_list", new JSONArray())
                            .put("update_idomag_list", new JSONArray()).put("party_list", new JSONArray()), null, null);
        }

        if ("/api/idomag/tutorialprogress".equals(path)) {
            return coreResponse(
                    new JSONObject().put("idomag_progress_id", req.optInt("idomag_progress_id", 100)),
                    req, new JSONObject().put("update_item_list", new JSONArray()),
                    new JSONObject().put("insert_idomag_list", new JSONArray()).put("insert_item_list", new JSONArray()), null);
        }

        if ("/api/achievement/currentinfo".equals(path)) {
            return coreResponse(deepCopyObj(achievementsData), req);
        }

        if ("/api/achievement/received".equals(path) || "/api/achievement/bulkreceived".equals(path)) {
            long targetId = req.optLong("achievement_id", 0);
            JSONArray updatedAchs = new JSONArray();
            JSONArray achList = achievementsData.optJSONArray("achievement_list");
            if (achList != null) {
                for (int i = 0; i < achList.length(); i++) {
                    JSONObject a = achList.optJSONObject(i);
                    if (a == null) continue;
                    if ("/api/achievement/bulkreceived".equals(path)) {
                        if (a.optInt("state", 0) == 2) {
                            a.put("state", 3).put("received_time", now);
                            updatedAchs.put(a);
                        }
                    } else {
                        if (a.optLong("achievement_id", -1) == targetId && a.optInt("state", 0) != 3) {
                            a.put("state", 3).put("received_time", now);
                            updatedAchs.put(a);
                            break;
                        }
                    }
                }
            }
            achievementsData.put("gold_trophy", achievementsData.optInt("gold_trophy", 120) + updatedAchs.length());
            persistAchievementsLocked();
            JSONObject reward = new JSONObject().put("category", 1).put("item_id", 100000002)
                    .put("num", 50 * Math.max(1, updatedAchs.length())).put("parameter", 0).put("drop_type", 0);
            JSONObject rep = new JSONObject();
            if ("/api/achievement/bulkreceived".equals(path)) {
                rep.put("daily_reward_item_list", new JSONArray());
                rep.put("limited_reward_item_list", new JSONArray());
                rep.put("permanently_reward_item_list", updatedAchs.length() > 0 ? new JSONArray().put(reward) : new JSONArray());
            } else {
                rep.put("reward_item_list", updatedAchs.length() > 0 ? new JSONArray().put(reward) : new JSONArray());
            }
            JSONObject ins = new JSONObject()
                    .put("achievement_list", new JSONArray()).put("item_list", new JSONArray())
                    .put("symbol_list", new JSONArray()).put("character_list", new JSONArray())
                    .put("character_base_list", new JSONArray()).put("known_character_id_list", new JSONArray())
                    .put("known_symbol_id_list", new JSONArray()).put("stamp_id_list", new JSONArray())
                    .put("idomag_list", new JSONArray());
            JSONObject upd = new JSONObject()
                    .put("achievement_list", updatedAchs)
                    .put("gold_trophy", achievementsData.optInt("gold_trophy", 120))
                    .put("silver_trophy", achievementsData.optInt("silver_trophy", 240))
                    .put("copper_trophy", achievementsData.optInt("copper_trophy", 360))
                    .put("item_list", new JSONArray()).put("character_list", new JSONArray())
                    .put("character_base_list", new JSONArray());
            return coreResponse(rep, req, upd, ins, null);
        }

        if ("/api/achievement/confirmed".equals(path)) {
            return coreResponse(new JSONObject(), req);
        }

        if ("/api/raid/geteventinfo".equals(path)) {
            return handleRaidGetEventInfo(req, save, now);
        }
        if ("/api/raid/battlestart".equals(path)) {
            return handleRaidBattleStart(req, save, now);
        }
        if ("/api/raid/battlefinish".equals(path)) {
            return handleRaidBattleFinish(req, save, now);
        }
        if ("/api/raid/battleretire".equals(path)) {
            return coreResponse(new JSONObject(), req);
        }
        if ("/api/raid/createidola".equals(path)) {
            return handleRaidCreateIdola(req, save, now);
        }
        if ("/api/raid/idolapreviewhistory".equals(path)) {
            return handleRaidPreviewHistory(req, save, now);
        }
        if ("/api/raid/idolapreviewfinish".equals(path)) {
            save.put("transform_idola_data", JSONObject.NULL);
            persistSaveLocked();
            return coreResponse(new JSONObject(), req);
        }

        if ("/api/party/set".equals(path)) {
            int partyNo = req.optInt("party_no", 1);
            JSONObject updInfo = req.optJSONObject("update_party_info");
            JSONArray parties = save.optJSONArray("party_list");
            if (parties == null || parties.length() == 0) { parties = defaultPartyList(0); save.put("party_list", parties); }
            JSONObject partyInfo;
            if (updInfo != null) {
                if (!updInfo.has("party_number") || updInfo.isNull("party_number")) updInfo.put("party_number", partyNo);
                if (updInfo.isNull("character_special_strength_value_list")) updInfo.put("character_special_strength_value_list", new JSONArray());
                if (updInfo.isNull("expected_rank_list")) updInfo.put("expected_rank_list", new JSONArray());
                if (updInfo.isNull("ant_expected_rank_list")) updInfo.put("ant_expected_rank_list", new JSONArray());
                recomputePartyStrength(updInfo, save);
                boolean replaced = false;
                for (int i = 0; i < parties.length(); i++) {
                    JSONObject p = parties.optJSONObject(i);
                    if (p != null && p.optInt("party_number", -1) == partyNo) {
                        parties.put(i, updInfo);
                        replaced = true;
                        break;
                    }
                }
                if (!replaced) parties.put(updInfo);
                persistSaveLocked();
                partyInfo = updInfo;
            } else {
                partyInfo = parties.optJSONObject(0);
                for (int i = 0; i < parties.length(); i++) {
                    JSONObject p = parties.optJSONObject(i);
                    if (p != null && p.optInt("party_number", -1) == partyNo) { partyInfo = p; break; }
                }
            }
            return coreResponse(new JSONObject(), req, new JSONObject().put("party_info", partyInfo), null, null);
        }

        if ("/api/party/setuse".equals(path)) {
            int partyNo = req.optInt("party_no", 1);
            int use = req.optInt("use", 1);
            if (use == 2) save.put("using_party_number_raid", partyNo);
            else if (use == 3) save.put("using_party_number_ant", partyNo);
            else save.put("using_party_number_quest", partyNo);
            persistSaveLocked();
            JSONObject r = new JSONObject()
                    .put("using_party_number_quest", save.optInt("using_party_number_quest", 1))
                    .put("using_party_number_raid", save.optInt("using_party_number_raid", 1))
                    .put("using_party_number_ant", save.optInt("using_party_number_ant", 1));
            return coreResponse(r, req);
        }

        if ("/api/user/setprofile".equals(path)) {
            boolean chg = false;
            JSONArray updChars = new JSONArray();
            if (req.has("avator_character_id") && !req.isNull("avator_character_id")) { save.put("avator_character_id", req.optLong("avator_character_id")); chg = true; }
            if (req.has("first_favorite_user_character_id") && !req.isNull("first_favorite_user_character_id")) { save.put("first_favorite_user_character_id", req.optLong("first_favorite_user_character_id")); chg = true; }
            if (req.has("second_favorite_user_character_id") && !req.isNull("second_favorite_user_character_id")) { save.put("second_favorite_user_character_id", req.optLong("second_favorite_user_character_id")); chg = true; }
            if (req.has("profile_comment") && !req.isNull("profile_comment")) { save.put("profile_comment", req.optString("profile_comment")); chg = true; }
            if (req.has("month") && !req.isNull("month")) { save.put("birth_month", req.optInt("month")); chg = true; }
            if (req.has("day") && !req.isNull("day")) { save.put("birth_day", req.optInt("day")); chg = true; }
            if (req.has("gender") && !req.isNull("gender")) {
                int g = req.optInt("gender", 1);
                save.put("gender", g);
                updChars.put(swapOrEnsureProtagonist(save, g, now));
                chg = true;
            }
            if (req.has("element") && !req.isNull("element")) { save.put("element", req.optInt("element")); chg = true; }
            if (chg) persistSaveLocked();
            JSONObject lendSet = save.optJSONObject("lend_character_set");
            if (lendSet == null) {
                lendSet = new JSONObject();
                String[] lks = {"fire", "water", "air", "earth", "all", "event", "raid", "ant"};
                for (String lk : lks) lendSet.put(lk, emptyLend());
            }
            JSONObject upd = new JSONObject()
                    .put("avator_character_id", save.optLong("avator_character_id", 1001))
                    .put("first_favorite_user_character_id", save.optLong("first_favorite_user_character_id", 1001))
                    .put("second_favorite_user_character_id", save.optLong("second_favorite_user_character_id", 0))
                    .put("profile_comment", save.optString("profile_comment", ""))
                    .put("birth_month", save.optInt("birth_month", 1))
                    .put("birth_day", save.optInt("birth_day", 1))
                    .put("gender", save.optInt("gender", 1))
                    .put("element", save.optInt("element", 1))
                    .put("update_character_list", updChars)
                    .put("lend_character_set", lendSet);
            return coreResponse(new JSONObject(), req, upd, null, null);
        }

        if ("/api/user/updateusername".equals(path)) {
            if (req.has("name") && !req.isNull("name") && req.optString("name").length() > 0) {
                save.put("name", req.optString("name"));
                persistSaveLocked();
            }
            return coreResponse(new JSONObject(), req, new JSONObject().put("name", save.optString("name", "Player")), null, null);
        }

        if ("/api/user/setgender".equals(path)) {
            int g = save.optInt("gender", 1);
            if (req.has("gender") && !req.isNull("gender")) {
                g = req.optInt("gender", 1);
                save.put("gender", g);
            }
            JSONObject heroObj = swapOrEnsureProtagonist(save, g, now);
            persistSaveLocked();
            JSONObject upd = new JSONObject()
                    .put("update_character_list", new JSONArray().put(heroObj));
            return coreResponse(new JSONObject(), req, upd, null, null);
        }

        if ("/api/user/setfirebase".equals(path)) {
            return coreResponse(new JSONObject(), req);
        }

        if ("/api/character/changelock".equals(path)) {
            long cid = req.optLong("target_user_character_id", 0);
            if (cid == 0) cid = req.optLong("user_character_id", 0);
            if (cid == 0) cid = req.optLong("id", 0);
            JSONArray chars = optArray(save, "char_list");
            JSONObject target = null;
            for (int i = 0; i < chars.length(); i++) {
                JSONObject c = chars.optJSONObject(i);
                if (c != null && c.optLong("id", 0) == cid) {
                    boolean nextLock = (req.has("is_lock") && !req.isNull("is_lock"))
                            ? req.optBoolean("is_lock") : !c.optBoolean("is_lock", false);
                    c.put("is_lock", nextLock);
                    target = c;
                    break;
                }
            }
            if (target != null) {
                persistSaveLocked();
                return coreResponse(new JSONObject(), req, new JSONObject().put("character_info", target), null, null);
            }
            return coreResponse(new JSONObject(), req);
        }

        if ("/api/character/goodbye".equals(path)) {
            return handleCharacterGoodbye(req, save);
        }

        if ("/api/symbol/lock".equals(path)) {
            long sid = req.optLong("user_symbol_id", 0);
            JSONArray syms = optArray(save, "symbol_list");
            JSONObject target = null;
            for (int i = 0; i < syms.length(); i++) {
                JSONObject sym = syms.optJSONObject(i);
                if (sym != null && sym.optLong("user_symbol_id", 0) == sid) {
                    boolean nextLock = (req.has("is_lock") && !req.isNull("is_lock"))
                            ? req.optBoolean("is_lock") : !sym.optBoolean("is_lock", false);
                    sym.put("is_lock", nextLock);
                    target = sym;
                    break;
                }
            }
            if (target != null) {
                persistSaveLocked();
                return coreResponse(new JSONObject(), req, new JSONObject().put("symbol_data", target), null, null);
            }
            return coreResponse(new JSONObject(), req);
        }

        if ("/api/symbol/sale".equals(path) || "/api/symbol/disassembly".equals(path)) {
            return handleSymbolSaleOrDisassembly(path, req, save);
        }

        // Catch-all using api_schemas.json
        storage.logInfo("Catch-all API hit: " + path);
        JSONObject schema = apiSchemas.optJSONObject(path);
        if (schema != null) {
            JSONObject rep = schema.has("replace") ? deepCopyObj(schema.optJSONObject("replace")) : new JSONObject();
            JSONObject upd = schema.has("update") && !schema.isNull("update") ? deepCopyObj(schema.optJSONObject("update")) : null;
            JSONObject ins = schema.has("insert") && !schema.isNull("insert") ? deepCopyObj(schema.optJSONObject("insert")) : null;
            JSONObject del = schema.has("delete") && !schema.isNull("delete") ? deepCopyObj(schema.optJSONObject("delete")) : null;
            return coreResponse(rep, req, upd, ins, del);
        }
        return coreResponse(new JSONObject(), req);
    }

    // ---- Specialized Handlers ----

    private JSONObject handleGachaExecute(JSONObject req, JSONObject save, long now) throws JSONException {
        long reqSchedId = req.optLong("schedule_id", 0);
        long reqGachaId = req.optLong("gacha_id", 0);
        long btnId = req.optLong("gacha_button_id", 0);
        boolean isUseTicket = req.optBoolean("is_use_ticket", false);

        JSONObject poolCfg = null;
        JSONObject btnCfg = null;
        for (int i = 0; i < gachaBanners.length(); i++) {
            JSONObject b = gachaBanners.optJSONObject(i);
            if (b == null) continue;
            if (b.optLong("schedule_id", 0) == reqSchedId || b.optLong("gacha_id", 0) == reqGachaId) {
                poolCfg = b;
                long gid = b.optLong("gacha_id", 0);
                JSONArray btns = b.optJSONArray("buttons");
                if (btns != null) {
                    for (int j = 0; j < btns.length(); j++) {
                        JSONObject rb = btns.optJSONObject(j);
                        if (rb != null && gid * 10L + rb.optLong("id_suffix", 1) == btnId) {
                            btnCfg = rb;
                            break;
                        }
                    }
                }
                break;
            }
        }

        String poolType = poolCfg != null ? poolCfg.optString("pool_type", "char_all") : "char_all";
        int count;
        if (btnCfg != null) {
            count = btnCfg.optInt("total_count", 1);
        } else {
            count = (btnId % 10L == 2L || req.optInt("count", 0) >= 10) ? 10 : 1;
        }
        int reqCnt = req.optInt("count", 0);
        if (reqCnt >= 1 && reqCnt <= 10 && btnCfg != null && btnCfg.optBoolean("ticket_bulk_consume", false)) {
            count = reqCnt;
        }

        JSONArray chars = save.optJSONArray("char_list");
        if (chars == null) { chars = new JSONArray(); save.put("char_list", chars); }
        JSONArray symbols = save.optJSONArray("symbol_list");
        if (symbols == null) { symbols = new JSONArray(); save.put("symbol_list", symbols); }

        long nextCharUid = 1000;
        for (int i = 0; i < chars.length(); i++) {
            JSONObject c = chars.optJSONObject(i);
            if (c != null) nextCharUid = Math.max(nextCharUid, c.optLong("id", 0));
        }
        nextCharUid++;

        long nextSymUid = 2000;
        for (int i = 0; i < symbols.length(); i++) {
            JSONObject s = symbols.optJSONObject(i);
            if (s != null) nextSymUid = Math.max(nextSymUid, s.optLong("user_symbol_id", 0));
        }
        nextSymUid++;

        JSONArray newChars = new JSONArray();
        JSONArray newBases = new JSONArray();
        JSONArray newKnownChars = new JSONArray();
        JSONArray newSyms = new JSONArray();
        JSONArray newKnownSyms = new JSONArray();
        JSONArray results = new JSONArray();
        List<JSONObject> histList = new ArrayList<JSONObject>();
        JSONArray oldHist = save.optJSONArray("gacha_history");
        if (oldHist != null) {
            for (int i = 0; i < oldHist.length(); i++) {
                JSONObject h = oldHist.optJSONObject(i);
                if (h != null) histList.add(h);
            }
        }
        int maxRarPulled = 3;

        if (poolType.startsWith("symbol_")) {
            JSONObject sSub = symbolGachaPool.optJSONObject("symbol_soul".equals(poolType) ? "soul" : "all");
            if (sSub == null) sSub = symbolGachaPool.optJSONObject("all");
            if (sSub == null) sSub = new JSONObject();
            for (int idx = 0; idx < count; idx++) {
                double roll = rng.nextDouble();
                int drawRar;
                if (count >= 10 && idx == count - 1) drawRar = roll < 0.35 ? 5 : 4;
                else drawRar = roll < 0.15 ? 5 : (roll < 0.45 ? 4 : 3);
                JSONArray bucket = sSub.optJSONArray(String.valueOf(drawRar));
                if (bucket == null || bucket.length() == 0) bucket = sSub.optJSONArray("5");
                JSONObject picked = (bucket != null && bucket.length() > 0)
                        ? bucket.optJSONObject(rng.nextInt(bucket.length()))
                        : new JSONObject("{\"symbol_id\":305000001,\"category\":3,\"rarelity\":5}");
                long sid = picked.optLong("symbol_id", 305000001);
                int scat = picked.optInt("category", 3);
                int srar = picked.optInt("rarelity", 5);
                maxRarPulled = Math.max(maxRarPulled, Math.min(5, srar));
                long usid = nextSymUid++;
                int sv = 800 + srar * 250;
                JSONObject newSym = new JSONObject()
                        .put("user_symbol_id", usid).put("symbol_id", sid).put("level", 1)
                        .put("is_lock", false).put("is_new", false)
                        .put("option_bonus_list", new JSONArray())
                        .put("next_option_bonus_list", new JSONArray())
                        .put("limited_ability_list", new JSONArray())
                        .put("created_at", now)
                        .put("strength_value_list", new JSONArray().put(sv).put(sv).put(sv));
                symbols.put(newSym);
                newSyms.put(newSym);
                addUniqueLong(save, "known_symbol_id_list", sid, newKnownSyms);
                results.put(new JSONObject()
                        .put("category", scat).put("user_character_id", 0)
                        .put("character_weapon_symbol_id", 0).put("character_soul_symbol_id", 0)
                        .put("user_symbol_id", usid).put("idomag_id", 0).put("item_id", 0)
                        .put("num", 1).put("is_prize", false)
                        .put("production_type", srar >= 5 ? 2 : (srar == 4 ? 1 : 0)));
                histList.add(0, new JSONObject().put("history_id", 0).put("item_id", sid)
                        .put("get_date", now).put("rarelity", srar).put("level", 1).put("num", 1));
            }
        } else {
            int elemFilter = 0;
            if (poolType.startsWith("char_elem_")) {
                try { elemFilter = Integer.parseInt(poolType.substring(poolType.lastIndexOf('_') + 1)); } catch (Exception ignored) {}
            }
            for (int idx = 0; idx < count; idx++) {
                double roll = rng.nextDouble();
                int drawRar;
                if ("char_ssr_only".equals(poolType)) drawRar = 5;
                else if ("char_sr_plus".equals(poolType)) drawRar = roll < 0.25 ? 5 : 4;
                else if (poolType.startsWith("char_elem_")) drawRar = roll < 0.10 ? 5 : 4;
                else if ("char_anniv_ssr_10th".equals(poolType) && count >= 10 && idx == count - 1) drawRar = 5;
                else if (count >= 10 && idx == count - 1) drawRar = roll < 0.30 ? 5 : 4;
                else drawRar = roll < 0.10 ? 5 : (roll < 0.35 ? 4 : 3);

                JSONArray bucket = charGachaPool.optJSONArray(String.valueOf(drawRar));
                if (bucket == null || bucket.length() == 0) bucket = charGachaPool.optJSONArray("5");
                List<JSONObject> cands = new ArrayList<JSONObject>();
                if (bucket != null) {
                    if (elemFilter > 0) {
                        for (int k = 0; k < bucket.length(); k++) {
                            JSONObject x = bucket.optJSONObject(k);
                            if (x != null && x.optInt("element", 0) == elemFilter) cands.add(x);
                        }
                    }
                    if (cands.isEmpty()) {
                        for (int k = 0; k < bucket.length(); k++) {
                            JSONObject x = bucket.optJSONObject(k);
                            if (x != null) cands.add(x);
                        }
                    }
                }
                JSONObject picked = !cands.isEmpty() ? cands.get(rng.nextInt(cands.size()))
                        : new JSONObject("{\"char_id\":10000201,\"element\":2,\"rarelity\":5}");
                long cid = picked.optLong("char_id", 10000201);
                int elem = picked.optInt("element", 2);
                int realRar = picked.optInt("rarelity", drawRar);
                maxRarPulled = Math.max(maxRarPulled, realRar);
                long uid = nextCharUid++;
                int sv = 2100 + realRar * 450;
                JSONObject newChar = new JSONObject()
                        .put("id", uid).put("char_id", cid).put("rarelity", realRar).put("level", 1)
                        .put("exp", 0).put("total_exp", 0).put("potential", 0).put("ability", 1)
                        .put("element", elem).put("is_lock", false).put("is_new", false)
                        .put("created_at", now)
                        .put("strength_value_list", new JSONArray().put(sv).put(sv).put(sv))
                        .put("special_strength_value_list", new JSONArray()).put("boost_level", 0);
                chars.put(newChar);
                newChars.put(newChar);
                ensureCharBaseExists(save, cid > 1000000L ? cid / 100L : cid, newBases);
                addUniqueLong(save, "known_character_id_list", cid, newKnownChars);
                results.put(new JSONObject()
                        .put("category", 21).put("user_character_id", uid)
                        .put("character_weapon_symbol_id", 0).put("character_soul_symbol_id", 0)
                        .put("user_symbol_id", 0).put("idomag_id", 0).put("item_id", 0)
                        .put("num", 1).put("is_prize", false)
                        .put("production_type", realRar >= 5 ? 2 : (realRar == 4 ? 1 : 0)));
                histList.add(0, new JSONObject().put("history_id", 0).put("item_id", 2100000000L + cid)
                        .put("get_date", now).put("rarelity", realRar).put("level", 1).put("num", 1));
            }
        }

        JSONArray newHist = new JSONArray();
        int limit = Math.min(100, histList.size());
        for (int i = 0; i < limit; i++) {
            JSONObject he = histList.get(i);
            he.put("history_id", i + 1);
            newHist.put(he);
        }

        JSONArray items = save.optJSONArray("item_list");
        if (items == null) { items = new JSONArray(); save.put("item_list", items); }
        JSONArray updatedItems = new JSONArray();
        long freeStone = save.optLong("free_stone", 999999);
        long ticketId = btnCfg != null ? btnCfg.optLong("ticket_id", 0) : 0;
        int ticketCost = btnCfg != null ? btnCfg.optInt("ticket_cost", 0) : 0;
        int costType = btnCfg != null ? btnCfg.optInt("cost_type", 1) : 1;
        long sdCost = btnCfg != null ? btnCfg.optLong("cost", 300) : (count >= 10 ? 3000 : 300);

        if (ticketId > 0 && (isUseTicket || costType == 0)) {
            int consumeN = Math.max(1, req.optInt("ticket_count", ticketCost > 0 ? ticketCost : 1));
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it != null && it.optLong("item_id", 0) == ticketId) {
                    it.put("num", Math.max(0, it.optLong("num", 0) - consumeN));
                    updatedItems.put(it);
                    break;
                }
            }
        } else if (sdCost > 0) {
            freeStone = Math.max(0, freeStone - sdCost);
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it != null && it.optInt("category", 0) == 1) {
                    long iid = it.optLong("item_id", 0);
                    if (iid >= 100000001L && iid <= 100000004L) {
                        if (iid == 100000002L) it.put("num", Math.max(0, it.optLong("num", 999999) - sdCost));
                        updatedItems.put(it);
                    }
                }
            }
        }

        save.put("free_stone", freeStone);
        save.put("gacha_history", newHist);
        persistSaveLocked();

        int prodTier = maxRarPulled >= 5 ? 3 : (maxRarPulled == 4 ? 2 : 1);
        JSONObject r = new JSONObject();
        r.put("gacha_result_list", results);
        r.put("type_production", prodTier);
        r.put("type_book", prodTier >= 3 ? 2 : 1);
        r.put("type_book_color", prodTier);
        r.put("next_gacha_id", reqGachaId);
        r.put("flag_retry", false);
        r.put("bonus_list", new JSONArray());
        r.put("gacha_box_result", new JSONObject("{\"is_dischage_pickup_item\":false,\"gacha_schedule_id\":0,\"next_gacha_box_set_no\":0,\"next_gacha_step\":0,\"next_gacha_button\":[]}"));
        r.put("gacha_onechance", new JSONObject("{\"num\":0,\"ended_at\":0,\"parameter\":0}"));

        JSONObject ins = new JSONObject()
                .put("character_list", newChars).put("character_base_list", newBases)
                .put("symbol_list", newSyms).put("item_list", new JSONArray())
                .put("known_character_id_list", newKnownChars).put("known_symbol_id_list", newKnownSyms);
        JSONObject upd = new JSONObject()
                .put("user_data", new JSONObject()
                        .put("free_stone", freeStone)
                        .put("paid_stone", save.optLong("paid_stone", 99999))
                        .put("money", save.optLong("money", 99999999)))
                .put("character_list", new JSONArray()).put("character_base_list", new JSONArray())
                .put("symbol_list", new JSONArray()).put("item_list", updatedItems);
        return coreResponse(r, req, upd, ins, null);
    }

    private JSONObject handleRaidGetEventInfo(JSONObject req, JSONObject save, long now) throws JSONException {
        Map<Long, JSONObject> uniqueIdolas = new LinkedHashMap<Long, JSONObject>();
        Iterator<String> it = idolaMap.keys();
        while (it.hasNext()) {
            JSONObject v = idolaMap.optJSONObject(it.next());
            if (v != null) uniqueIdolas.put(v.optLong("main", 50000100), v);
        }
        List<JSONObject> templates = new ArrayList<JSONObject>(uniqueIdolas.values());
        if (templates.isEmpty()) {
            templates.add(new JSONObject("{\"main\":50000100,\"law\":50000110,\"chaos\":50000120,\"elem\":1}"));
        }
        String[] names = {
            "白羊騎士団", "帝国軍精鋭", "解放軍部隊", "ヴァンドール旅団",
            "星獣討伐隊", "ゾディアート", "アークス隊員", "キャンシード軍",
            "レグルス守備隊", "オデッセイ号", "アルタイル", "ベガ"
        };
        int[][] rankSpecs = {
            {3, 30, 240000, 80000, 750},
            {5, 50, 420000, 140000, 1000},
            {7, 70, 680000, 220000, 1300},
            {8, 80, 850000, 280000, 1500},
            {9, 90, 1050000, 350000, 1700},
            {10, 100, 1300000, 420000, 1900},
            {11, 100, 1600000, 520000, 2100}
        };

        JSONArray oldPool = save.optJSONArray("raid_boss_pool");
        JSONArray bossPool = new JSONArray();
        if (oldPool != null) {
            for (int i = 0; i < oldPool.length(); i++) {
                JSONObject b = oldPool.optJSONObject(i);
                if (b == null) continue;
                JSONObject di = b.optJSONObject("detail_info");
                JSONObject mc = di != null ? di.optJSONObject("main_core_param") : null;
                if (mc != null && mc.optInt("hp", 0) > 0) bossPool.put(b);
            }
        }
        long nextIid = save.optLong("raid_next_idola_id", 9100);
        while (bossPool.length() < 8) {
            JSONObject tpl = templates.get(rng.nextInt(templates.size()));
            int[] rs = rankSpecs[rng.nextInt(rankSpecs.length)];
            int rk = rs[0], lv = rs[1], mhp = rs[2], shp = rs[3], atk = rs[4];
            int mElem = tpl.optInt("elem", 0);
            if (mElem <= 0) mElem = 1 + rng.nextInt(4);
            int lElem = 1 + rng.nextInt(4);
            int cElem = 1 + rng.nextInt(4);
            JSONObject di = new JSONObject();
            di.put("level", lv).put("idola_rank", rk)
                    .put("teamAI", tpl.optLong("team_ai", 30000001))
                    .put("battle_field_id", 1)
                    .put("main_core_character_id", tpl.optLong("main", 50000100))
                    .put("main_core_param", makeCore(tpl.optLong("main", 50000100), mElem, mhp, atk, tpl.optJSONArray("main_skills")))
                    .put("sub_law_core_param", makeCore(tpl.optLong("law", 50000110), lElem, shp, (int) (atk * 0.85), tpl.optJSONArray("law_skills")))
                    .put("sub_chaos_core_param", makeCore(tpl.optLong("chaos", 50000120), cElem, shp, (int) (atk * 0.85), tpl.optJSONArray("chaos_skills")));
            JSONObject boss = new JSONObject();
            boss.put("idola_id", nextIid).put("sort_id", nextIid)
                    .put("end_date", now + 86400L * 7L)
                    .put("current_room_people", 1 + rng.nextInt(5))
                    .put("defeated_characters_count", 0).put("total_turn", 0)
                    .put("creator_name", names[rng.nextInt(names.length)])
                    .put("is_attack", 0).put("rescue_name", "")
                    .put("detail_info", di);
            bossPool.put(boss);
            nextIid++;
        }
        save.put("raid_boss_pool", bossPool);
        save.put("raid_next_idola_id", nextIid);
        persistSaveLocked();

        JSONObject schemaEntry = apiSchemas.optJSONObject("/api/raid/geteventinfo");
        JSONObject rep = (schemaEntry != null && schemaEntry.optJSONObject("replace") != null)
                ? deepCopyObj(schemaEntry.optJSONObject("replace")) : new JSONObject();
        rep.put("raid_event_info", new JSONObject().put("event_id", 1).put("event_name", "イドラバトル")
                .put("state", 1).put("end_date", now + 86400L * 365L));
        rep.put("normal_idola_list", bossPool);
        rep.put("rescue_idola_list", new JSONArray());
        Object td = save.has("transform_idola_data") ? save.get("transform_idola_data") : JSONObject.NULL;
        rep.put("transform_idola_data", td == null ? JSONObject.NULL : td);
        rep.put("creator_result", JSONObject.NULL);
        rep.put("creator_ranking_reward_notice", JSONObject.NULL);
        rep.put("suppression_ranking_reward_notice", JSONObject.NULL);

        Calendar cal = Calendar.getInstance();
        int dowMon0 = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7; // Mon=0..Sun=6
        int dailyElem = (dowMon0 % 4) + 1;
        rep.put("raid_daily_buff", new JSONObject()
                .put("group_id", 1).put("is_event", 0).put("army", 0).put("element", dailyElem)
                .put("detail_list", new JSONArray("[{\"param\":1,\"coefficient\":120},{\"param\":2,\"coefficient\":120}]"))
                .put("param", 2).put("coefficient", 120));
        long totalScore = save.optLong("raid_total_score", 10000);
        long suppScore = save.optLong("raid_suppression_score", 10000);
        long stageExp = save.optLong("raid_stage_rank_exp", 5000);
        rep.put("total_score", totalScore);
        rep.put("suppression_score", suppScore);
        rep.put("total_stage_rank_exp", stageExp);
        rep.put("raid_ranking_info", new JSONObject()
                .put("profile_id", save.optLong("profile_id", 197901504))
                .put("score_point", totalScore).put("raid_rank", 1).put("score_rank", 1)
                .put("friend_profile", buildFriendProfile(save, now)));
        return coreResponse(rep, req);
    }

    private JSONObject buildFriendProfile(JSONObject save, long now) throws JSONException {
        return new JSONObject()
                .put("follow_state", 0)
                .put("profile_id", save.optLong("profile_id", 197901504))
                .put("name", save.optString("name", "kanade"))
                .put("birth_month", save.optInt("birth_month", 1))
                .put("birth_day", save.optInt("birth_day", 1))
                .put("rank", save.optInt("rank", 200))
                .put("avator_character_id", save.optLong("avator_character_id", 10000201))
                .put("profile_comment", save.optString("profile_comment", ""))
                .put("last_login_at", now)
                .put("follow_count", 0).put("follower_count", 0)
                .put("participating_guild_list", new JSONArray());
    }

    private JSONObject handleRaidBattleStart(JSONObject req, JSONObject save, long now) throws JSONException {
        long targetIid = req.optLong("idola_id", 0);
        int partyNo = req.optInt("party_no", save.optInt("using_party_number_raid", 1));
        JSONArray bossPool = optArray(save, "raid_boss_pool");
        JSONObject targetBoss = null;
        for (int i = 0; i < bossPool.length(); i++) {
            JSONObject b = bossPool.optJSONObject(i);
            if (b != null && b.optLong("idola_id", 0) == targetIid) { targetBoss = b; break; }
        }
        if (targetBoss == null) {
            JSONObject td = save.optJSONObject("transform_idola_data");
            if (td != null && td.optLong("idola_id", 0) == targetIid) targetBoss = td;
        }
        if (targetBoss == null && bossPool.length() > 0) {
            targetBoss = bossPool.optJSONObject(0);
            if (targetBoss != null) targetIid = targetBoss.optLong("idola_id", targetIid);
        }

        JSONObject detailInfo = (targetBoss != null && targetBoss.optJSONObject("detail_info") != null)
                ? targetBoss.optJSONObject("detail_info")
                : new JSONObject()
                        .put("level", 80).put("idola_rank", 8).put("teamAI", 30000001)
                        .put("battle_field_id", 1).put("main_core_character_id", 50000100)
                        .put("main_core_param", makeCore(50000100, 1, 850000, 1500, null))
                        .put("sub_law_core_param", makeCore(50000110, 2, 280000, 1200, null))
                        .put("sub_chaos_core_param", makeCore(50000120, 3, 280000, 1200, null));

        JSONArray parties = optArray(save, "party_list");
        JSONObject chosenParty = null;
        for (int i = 0; i < parties.length(); i++) {
            JSONObject p = parties.optJSONObject(i);
            if (p != null && (p.optInt("party_no", -1) == partyNo || p.optInt("party_number", -1) == partyNo)) {
                chosenParty = p;
                break;
            }
        }
        if (chosenParty == null && parties.length() > 0) chosenParty = parties.optJSONObject(0);

        save.put("active_raid_idola_id", targetIid);
        save.put("using_party_number_raid", partyNo);
        persistSaveLocked();

        JSONObject r = new JSONObject();
        r.put("battle_idola_data", detailInfo);
        r.put("idola_battle_member_list", chosenParty != null ? chosenParty : JSONObject.NULL);
        r.put("idola_support_member", JSONObject.NULL);
        r.put("raid_battle_id", (now % 10000000L) + 1L);
        r.put("using_party_number_raid", partyNo);
        return coreResponse(r, req, new JSONObject()
                .put("raid_stamina", save.optInt("raid_stamina", 10))
                .put("raid_stamina_last_change_time", now), null, null);
    }

    private JSONObject handleRaidBattleFinish(JSONObject req, JSONObject save, long now) throws JSONException {
        long dmgMain = req.optLong("main_core_damage", 0);
        long dmgLaw = req.optLong("sub_law_core_damage", 0);
        long dmgChaos = req.optLong("sub_chaos_core_damage", 0);
        long dmgTotal = req.optLong("damage_total", dmgMain + dmgLaw + dmgChaos);
        long attackScore = Math.max(1000L, dmgTotal / 10L);
        long activeIid = save.optLong("active_raid_idola_id", 0);

        JSONArray bossPool = optArray(save, "raid_boss_pool");
        int bossRank = 7;
        boolean isDefeated = false;
        for (int i = 0; i < bossPool.length(); i++) {
            JSONObject b = bossPool.optJSONObject(i);
            if (b != null && b.optLong("idola_id", 0) == activeIid) {
                JSONObject di = b.optJSONObject("detail_info");
                if (di != null) {
                    bossRank = di.optInt("idola_rank", 7);
                    JSONObject mc = di.optJSONObject("main_core_param");
                    if (mc != null) {
                        long nhp = Math.max(0, mc.optLong("hp", 0) - dmgMain);
                        mc.put("hp", nhp);
                        if (nhp <= 0) isDefeated = true;
                    }
                    JSONObject lc = di.optJSONObject("sub_law_core_param");
                    if (lc != null) lc.put("hp", Math.max(0, lc.optLong("hp", 0) - dmgLaw));
                    JSONObject cc = di.optJSONObject("sub_chaos_core_param");
                    if (cc != null) cc.put("hp", Math.max(0, cc.optLong("hp", 0) - dmgChaos));
                }
                b.put("is_attack", 1);
                b.put("total_turn", b.optInt("total_turn", 0) + req.optInt("elapsed_turn_count", 1));
                break;
            }
        }

        int killMult = isDefeated ? 2 : 1;
        JSONArray drops = new JSONArray();
        drops.put(new JSONObject().put("category", 1).put("item_id", 100000001).put("num", 15000L * bossRank * killMult).put("parameter", 0).put("drop_type", 1));
        drops.put(new JSONObject().put("category", 1).put("item_id", 100000004).put("num", 100L * bossRank * killMult).put("parameter", 0).put("drop_type", 1));
        drops.put(new JSONObject().put("category", 1).put("item_id", 100000002).put("num", isDefeated ? 100 : 30).put("parameter", 0).put("drop_type", 2));
        drops.put(new JSONObject().put("category", 6).put("item_id", 600000001).put("num", Math.max(1, (bossRank / 3) * killMult)).put("parameter", 0).put("drop_type", 2));
        drops.put(new JSONObject().put("category", 6).put("item_id", 600000100).put("num", Math.max(2, (bossRank / 2) * killMult)).put("parameter", 0).put("drop_type", 1));

        JSONArray itemList = save.optJSONArray("item_list");
        if (itemList == null) { itemList = new JSONArray(); save.put("item_list", itemList); }
        JSONArray updatedItems = new JSONArray();
        for (int i = 0; i < drops.length(); i++) {
            JSONObject d = drops.optJSONObject(i);
            long diid = d.optLong("item_id");
            JSONObject found = null;
            for (int j = 0; j < itemList.length(); j++) {
                JSONObject it = itemList.optJSONObject(j);
                if (it != null && it.optLong("item_id", 0) == diid) {
                    it.put("num", it.optLong("num", 0) + d.optLong("num", 0));
                    found = it;
                    break;
                }
            }
            if (found == null) {
                found = deepCopyObj(d);
                itemList.put(found);
            }
            updatedItems.put(found);
        }

        JSONArray bondGains = new JSONArray();
        int usedPno = save.optInt("using_party_number_raid", 1);
        Map<Long, JSONObject> charsByUid = new HashMap<Long, JSONObject>();
        JSONArray chars = optArray(save, "char_list");
        for (int i = 0; i < chars.length(); i++) {
            JSONObject c = chars.optJSONObject(i);
            if (c != null) charsByUid.put(c.optLong("id", 0), c);
        }
        Set<Long> seenBase = new HashSet<Long>();
        JSONArray parties = optArray(save, "party_list");
        for (int i = 0; i < parties.length(); i++) {
            JSONObject p = parties.optJSONObject(i);
            if (p != null && (p.optInt("party_no", -1) == usedPno || p.optInt("party_number", -1) == usedPno)) {
                String[] sks = {"law_member_list", "chaos_member_list", "law", "chaos"};
                for (String sk : sks) {
                    JSONArray ms = p.optJSONArray(sk);
                    if (ms == null) continue;
                    for (int j = 0; j < ms.length(); j++) {
                        JSONObject m = ms.optJSONObject(j);
                        if (m == null) continue;
                        JSONObject ch = charsByUid.get(m.optLong("user_character_id", 0));
                        if (ch != null) {
                            long cbid = ch.optLong("char_id", 0) / 100L;
                            if (cbid > 0 && seenBase.add(cbid)) {
                                bondGains.put(new JSONObject().put("character_base_id", cbid).put("bond_point", 150 * killMult));
                            }
                        }
                    }
                }
                break;
            }
        }

        long beforeExp = save.optLong("raid_stage_rank_exp", 5000);
        long afterExp = beforeExp + (isDefeated ? 1200 : 500);
        long bonusSc = isDefeated ? (5000L * bossRank) : 500L;
        long totalScore = save.optLong("raid_total_score", 10000) + attackScore + bonusSc;
        long suppScore = save.optLong("raid_suppression_score", 10000) + attackScore + bonusSc;
        save.put("raid_boss_pool", bossPool);
        save.put("raid_total_score", totalScore);
        save.put("raid_suppression_score", suppScore);
        save.put("raid_stage_rank_exp", afterExp);
        persistSaveLocked();

        JSONObject r = new JSONObject();
        r.put("attack_score", attackScore);
        r.put("total_score", totalScore);
        r.put("suppression_score", suppScore);
        r.put("total_stage_rank_exp", afterExp);
        r.put("before_stage_rank_exp", beforeExp);
        r.put("drop", drops);
        r.put("user_profile", buildFriendProfile(save, now));
        r.put("rescue_data", new JSONObject()
                .put("rescue_profile_list", new JSONArray())
                .put("guild_rescue_data_list", new JSONArray())
                .put("last_rescue_request_at", now));
        r.put("bond_reward_list", new JSONArray());
        r.put("character_get_bond_point_list", bondGains);
        r.put("support_character_get_bond_point", JSONObject.NULL);
        r.put("support_user_data", JSONObject.NULL);
        r.put("idomag_meter_consume_result", new JSONArray());
        r.put("bonus_score", bonusSc);

        JSONObject upd = new JSONObject()
                .put("user_data", new JSONObject()
                        .put("rank", save.optInt("rank", 200))
                        .put("exp", save.optLong("exp", 0))
                        .put("sum_exp", save.optLong("sum_exp", 5001549))
                        .put("stamina", save.optInt("stamina", 250))
                        .put("stamina_last_change_time", now)
                        .put("raid_stamina", save.optInt("raid_stamina", 10))
                        .put("raid_stamina_last_change_time", now)
                        .put("free_stone", save.optLong("free_stone", 999999))
                        .put("paid_stone", save.optLong("paid_stone", 99999))
                        .put("money", save.optLong("money", 99999999)))
                .put("character_list", new JSONArray())
                .put("character_base_list", new JSONArray())
                .put("item_list", updatedItems);
        JSONObject ins = new JSONObject()
                .put("character_base_list", new JSONArray()).put("item_list", new JSONArray())
                .put("symbol_list", new JSONArray()).put("quest_list", new JSONArray())
                .put("known_symbol_id_list", new JSONArray()).put("release_id_list", new JSONArray());
        return coreResponse(r, req, upd, ins, null);
    }

    private JSONObject handleRaidCreateIdola(JSONObject req, JSONObject save, long now) throws JSONException {
        Map<Long, JSONObject> charsByUid = new HashMap<Long, JSONObject>();
        JSONArray chars = optArray(save, "char_list");
        for (int i = 0; i < chars.length(); i++) {
            JSONObject c = chars.optJSONObject(i);
            if (c != null) charsByUid.put(c.optLong("id", 0), c);
        }

        long mainUid = req.optLong("main_core_user_character_id", 0);
        List<Long> lawUids = extractNonZeroLongs(req.optJSONArray("law_core_user_character_id_list"));
        List<Long> chaosUids = extractNonZeroLongs(req.optJSONArray("chaos_core_user_character_id_list"));
        if (mainUid == 0) {
            if (!lawUids.isEmpty()) mainUid = lawUids.get(0);
            else if (!chaosUids.isEmpty()) mainUid = chaosUids.get(0);
        }

        JSONObject leader = charsByUid.get(mainUid);
        String leaderCid = leader != null ? String.valueOf(leader.optLong("char_id", 10000201)) : "10000201";
        JSONObject imap = idolaMap.optJSONObject(leaderCid);
        if (imap == null) imap = new JSONObject("{\"main\":50000200,\"law\":50000210,\"chaos\":50000220,\"elem\":2}");

        int mainElem = (leader != null && leader.optInt("element", 0) > 0) ? leader.optInt("element") : imap.optInt("elem", 2);
        JSONObject lawChar = !lawUids.isEmpty() ? charsByUid.get(lawUids.get(0)) : leader;
        JSONObject chaosChar = !chaosUids.isEmpty() ? charsByUid.get(chaosUids.get(0)) : leader;
        int lawElem = (lawChar != null && lawChar.optInt("element", 0) > 0) ? lawChar.optInt("element") : mainElem;
        int chaosElem = (chaosChar != null && chaosChar.optInt("element", 0) > 0) ? chaosChar.optInt("element") : mainElem;

        long mainCid = imap.optLong("main", 50000200);
        long lawCid = imap.optLong("law", 50000210);
        long chaosCid = imap.optLong("chaos", 50000220);

        List<Long> selectedUids = new ArrayList<Long>();
        if (mainUid != 0) selectedUids.add(mainUid);
        for (Long u : lawUids) if (!selectedUids.contains(u)) selectedUids.add(u);
        for (Long u : chaosUids) if (!selectedUids.contains(u)) selectedUids.add(u);

        int totalLvScore = 0;
        boolean anySelected = false;
        for (Long u : selectedUids) {
            JSONObject c = charsByUid.get(u);
            if (c != null) {
                anySelected = true;
                totalLvScore += c.optInt("level", 1) + (c.optInt("rarelity", 1) >= 6 ? 2 : 0) + c.optInt("potential", 0);
            }
        }
        if (!anySelected && leader != null) {
            totalLvScore = leader.optInt("level", 1) + (leader.optInt("rarelity", 1) >= 6 ? 2 : 0) + leader.optInt("potential", 0);
        }

        int[][] table = {
            {801, 11, 100, 1800000, 600000, 2200},
            {651, 10, 100, 1500000, 500000, 2000},
            {501,  9,  90, 1200000, 400000, 1800},
            {451,  8,  80, 1000000, 350000, 1650},
            {401,  7,  70,  850000, 300000, 1500},
            {351,  6,  60,  700000, 250000, 1350},
            {301,  5,  50,  580000, 200000, 1200},
            {251,  4,  40,  460000, 160000, 1050},
            {201,  3,  30,  360000, 120000,  900},
            {151,  2,  20,  260000,  90000,  750},
            {  0,  1,  10,  180000,  60000,  600}
        };
        int idolaRank = 1, idolaLv = 10, mainHp = 180000, subHp = 60000, idolaAtk = 600;
        for (int[] row : table) {
            if (totalLvScore >= row[0]) {
                idolaRank = row[1]; idolaLv = row[2]; mainHp = row[3]; subHp = row[4]; idolaAtk = row[5];
                break;
            }
        }

        JSONObject di = new JSONObject()
                .put("level", idolaLv).put("idola_rank", idolaRank)
                .put("teamAI", imap.optLong("team_ai", 30000001))
                .put("battle_field_id", 1)
                .put("main_core_character_id", mainCid)
                .put("main_core_param", makeCore(mainCid, mainElem, mainHp, idolaAtk, imap.optJSONArray("main_skills")))
                .put("sub_law_core_param", makeCore(lawCid, lawElem, subHp, (int) (idolaAtk * 0.85), imap.optJSONArray("law_skills")))
                .put("sub_chaos_core_param", makeCore(chaosCid, chaosElem, subHp, (int) (idolaAtk * 0.85), imap.optJSONArray("chaos_skills")));
        JSONObject td = new JSONObject()
                .put("idola_id", now % 1000000L).put("sort_id", 1)
                .put("end_date", now + 86400L).put("current_room_people", 0)
                .put("defeated_characters_count", 0).put("total_turn", 0)
                .put("creator_name", save.optString("name", "kanade"))
                .put("is_attack", 0).put("rescue_name", "")
                .put("detail_info", di);
        save.put("transform_idola_data", td);
        persistSaveLocked();

        JSONObject r = new JSONObject()
                .put("transform_idola_data", td)
                .put("tutorial_progress_key", save.optLong("tutorial_progress_key", Long.MAX_VALUE))
                .put("tutorial_progress_key2", save.optLong("tutorial_progress_key2", Long.MAX_VALUE));
        JSONObject upd = new JSONObject().put("special_mission_list", new JSONArray()).put("item_list", new JSONArray());
        JSONObject ins = new JSONObject().put("item_list", new JSONArray()).put("symbol_list", new JSONArray())
                .put("known_symbol_id_list", new JSONArray()).put("idomag_list", new JSONArray());
        return coreResponse(r, req, upd, ins, null);
    }

    private JSONObject handleRaidPreviewHistory(JSONObject req, JSONObject save, long now) throws JSONException {
        JSONObject td = save.optJSONObject("transform_idola_data");
        if (td == null || td.optJSONObject("detail_info") == null || td.optJSONObject("detail_info").optJSONObject("main_core_param") == null) {
            JSONObject di = new JSONObject()
                    .put("level", 100).put("idola_rank", 1).put("teamAI", 30000001)
                    .put("battle_field_id", 1).put("main_core_character_id", 50000100)
                    .put("main_core_param", makeCore(50000100, 1, 600000, 1200, new JSONArray()))
                    .put("sub_law_core_param", makeCore(50000100, 1, 200000, 1200, new JSONArray()))
                    .put("sub_chaos_core_param", makeCore(50000100, 1, 200000, 1200, new JSONArray()));
            td = new JSONObject()
                    .put("idola_id", now % 1000000L).put("sort_id", 1)
                    .put("end_date", now + 86400L).put("current_room_people", 0)
                    .put("defeated_characters_count", 0).put("total_turn", 0)
                    .put("creator_name", save.optString("name", "kanade"))
                    .put("is_attack", 0).put("rescue_name", "")
                    .put("detail_info", di);
        }
        return coreResponse(new JSONObject()
                .put("log_list", new JSONArray())
                .put("target_suppression_bonus", 100)
                .put("idola_treasure_list", new JSONArray())
                .put("transform_idola_data", td), req);
    }

    private JSONObject handleCharacterGoodbye(JSONObject req, JSONObject save) throws JSONException {
        Set<Long> targetIds = new HashSet<Long>();
        JSONArray rawIds = req.optJSONArray("target_user_character_id_list");
        if (rawIds != null) {
            for (int i = 0; i < rawIds.length(); i++) {
                if (!rawIds.isNull(i)) targetIds.add(rawIds.optLong(i));
            }
        }
        long fav1 = save.optLong("first_favorite_user_character_id", 0);
        long fav2 = save.optLong("second_favorite_user_character_id", 0);
        if ((fav1 != 0 && targetIds.contains(fav1)) || (fav2 != 0 && targetIds.contains(fav2))) {
            JSONObject resp = coreResponse(new JSONObject(), req,
                    new JSONObject().put("character_list", new JSONArray()).put("item_list", new JSONArray())
                            .put("character_base_list", new JSONArray()).put("party_list", new JSONArray()),
                    new JSONObject().put("item_list", new JSONArray()),
                    new JSONObject().put("character_info_list", new JSONArray()));
            resp.put("result_code", "1");
            return resp;
        }

        JSONArray chars = optArray(save, "char_list");
        JSONArray deletedChars = new JSONArray();
        JSONArray remainingChars = new JSONArray();
        Set<Long> deletedIdSet = new HashSet<Long>();
        for (int i = 0; i < chars.length(); i++) {
            JSONObject c = chars.optJSONObject(i);
            if (c == null) continue;
            long uid = c.optLong("id", 0);
            if (targetIds.contains(uid) && !c.optBoolean("is_lock", false)) {
                deletedChars.put(c);
                deletedIdSet.add(uid);
            } else {
                remainingChars.put(c);
            }
        }

        JSONObject goodbyeTbl = symbolMaster.optJSONObject("char_goodbye_by_rarity");
        Map<Long, long[]> deltas = new LinkedHashMap<Long, long[]>();
        for (int i = 0; i < deletedChars.length(); i++) {
            JSONObject c = deletedChars.optJSONObject(i);
            String rarKey = String.valueOf(c.optInt("rarelity", 3));
            JSONArray rList = goodbyeTbl != null ? goodbyeTbl.optJSONArray(rarKey) : null;
            if (rList != null) {
                for (int j = 0; j < rList.length(); j++) {
                    JSONArray pair = rList.optJSONArray(j);
                    if (pair == null || pair.length() < 2) continue;
                    long iid = pair.optLong(0);
                    long qty = pair.optLong(1);
                    long[] prev = deltas.get(iid);
                    if (prev == null) deltas.put(iid, new long[]{6, qty});
                    else prev[1] += qty;
                }
            }
        }

        save.put("char_list", remainingChars);
        JSONArray updatedItems = new JSONArray();
        JSONArray insertedItems = new JSONArray();
        creditItems(save, deltas, updatedItems, insertedItems);

        JSONArray parties = optArray(save, "party_list");
        JSONArray updatedParties = new JSONArray();
        for (int i = 0; i < parties.length(); i++) {
            JSONObject p = parties.optJSONObject(i);
            if (p == null) continue;
            boolean changed = false;
            String[] sks = {"law", "chaos"};
            for (String sk : sks) {
                JSONArray slots = p.optJSONArray(sk);
                if (slots == null) continue;
                for (int j = 0; j < slots.length(); j++) {
                    JSONObject sl = slots.optJSONObject(j);
                    if (sl != null && deletedIdSet.contains(sl.optLong("user_character_id", 0))) {
                        sl.put("user_character_id", 0).put("user_weapon_symbol_id", 0).put("user_soul_symbol_id", 0);
                        changed = true;
                    }
                }
            }
            if (changed) {
                recomputePartyStrength(p, save);
                updatedParties.put(p);
            }
        }

        JSONObject lendSet = save.optJSONObject("lend_character_set");
        if (lendSet != null) {
            Iterator<String> lit = lendSet.keys();
            while (lit.hasNext()) {
                JSONObject lv = lendSet.optJSONObject(lit.next());
                if (lv != null && deletedIdSet.contains(lv.optLong("user_character_id", 0))) {
                    lv.put("user_character_id", 0).put("user_weapon_symbol_id", 0).put("user_soul_symbol_id", 0);
                }
            }
        }

        JSONArray idolaSets = optArray(save, "idola_create_set_list");
        for (int i = 0; i < idolaSets.length(); i++) {
            JSONObject iset = idolaSets.optJSONObject(i);
            if (iset == null) continue;
            String[] lks = {"law_character_id_list", "chaos_character_id_list"};
            for (String lk : lks) {
                JSONArray lst = iset.optJSONArray(lk);
                if (lst != null) {
                    for (int j = 0; j < lst.length(); j++) {
                        if (deletedIdSet.contains(lst.optLong(j, 0))) lst.put(j, 0);
                    }
                }
            }
        }

        persistSaveLocked();
        return coreResponse(new JSONObject(), req,
                new JSONObject().put("character_list", new JSONArray()).put("item_list", updatedItems)
                        .put("character_base_list", new JSONArray()).put("party_list", updatedParties),
                new JSONObject().put("item_list", insertedItems),
                new JSONObject().put("character_info_list", deletedChars));
    }

    private JSONObject handleSymbolSaleOrDisassembly(String path, JSONObject req, JSONObject save) throws JSONException {
        Set<Long> targetIds = new HashSet<Long>();
        JSONArray rawIds = req.optJSONArray("user_symbol_id_list");
        if (rawIds != null) {
            for (int i = 0; i < rawIds.length(); i++) {
                if (!rawIds.isNull(i)) targetIds.add(rawIds.optLong(i));
            }
        }

        JSONArray syms = optArray(save, "symbol_list");
        List<JSONObject> deletedSyms = new ArrayList<JSONObject>();
        JSONArray deletedIds = new JSONArray();
        Set<Long> deletedIdSet = new HashSet<Long>();
        JSONArray remainingSyms = new JSONArray();
        for (int i = 0; i < syms.length(); i++) {
            JSONObject sym = syms.optJSONObject(i);
            if (sym == null) continue;
            long uid = sym.optLong("user_symbol_id", 0);
            if (targetIds.contains(uid) && !sym.optBoolean("is_lock", false)) {
                deletedSyms.add(sym);
                deletedIds.put(uid);
                deletedIdSet.add(uid);
            } else {
                remainingSyms.put(sym);
            }
        }

        JSONObject symMetaMap = symbolMaster.optJSONObject("symbols");
        JSONObject symRarMap = symbolMaster.optJSONObject("symbol_rarelity");
        Map<Long, long[]> deltas = new LinkedHashMap<Long, long[]>();
        for (JSONObject sym : deletedSyms) {
            long symId = sym.optLong("symbol_id", 0);
            int lv = Math.max(1, Math.min(10, sym.optInt("level", 1)));
            JSONArray meta = symMetaMap != null ? symMetaMap.optJSONArray(String.valueOf(symId)) : null;
            int rar, spPat;
            long fragId;
            if (meta != null && meta.length() >= 3) {
                rar = meta.optInt(0, 1);
                spPat = meta.optInt(1, 0);
                fragId = meta.optLong(2, 0);
            } else {
                rar = (int) Math.max(1, Math.min(6, (symId / 1000000L) % 10L));
                spPat = 0;
                fragId = (symId < 300000000L ? 800000000L : 900000000L) + (symId % 100000000L);
            }
            String rarKey = (spPat != 0 && symRarMap != null && symRarMap.has(String.valueOf(spPat)))
                    ? String.valueOf(spPat) : String.valueOf(rar);
            JSONObject rtbl = symRarMap != null ? symRarMap.optJSONObject(rarKey) : null;
            if (rtbl == null && symRarMap != null) rtbl = symRarMap.optJSONObject("1");

            if ("/api/symbol/sale".equals(path)) {
                JSONArray mList = rtbl != null ? rtbl.optJSONArray("obtain_meseta") : null;
                long gain = (mList != null && mList.length() > 0)
                        ? mList.optLong(Math.min(lv - 1, mList.length() - 1), 500) : 500;
                long[] prev = deltas.get(100000004L);
                if (prev == null) deltas.put(100000004L, new long[]{1, Math.max(0, gain)});
                else prev[1] += Math.max(0, gain);
            } else {
                JSONArray fList = rtbl != null ? rtbl.optJSONArray("obtain_fragment") : null;
                long gain = (fList != null && fList.length() > 0)
                        ? fList.optLong(Math.min(lv - 1, fList.length() - 1), 1) : 1;
                if (fragId > 0 && gain > 0) {
                    long fcat = symId < 300000000L ? 8 : 9;
                    long[] prev = deltas.get(fragId);
                    if (prev == null) deltas.put(fragId, new long[]{fcat, gain});
                    else prev[1] += gain;
                }
            }
        }

        save.put("symbol_list", remainingSyms);
        JSONArray updatedItems = new JSONArray();
        JSONArray insertedItems = new JSONArray();
        creditItems(save, deltas, updatedItems, insertedItems);

        JSONArray parties = optArray(save, "party_list");
        JSONArray updatedParties = new JSONArray();
        for (int i = 0; i < parties.length(); i++) {
            JSONObject p = parties.optJSONObject(i);
            if (p == null) continue;
            boolean changed = false;
            String[] sks = {"law", "chaos"};
            for (String sk : sks) {
                JSONArray slots = p.optJSONArray(sk);
                if (slots == null) continue;
                for (int j = 0; j < slots.length(); j++) {
                    JSONObject sl = slots.optJSONObject(j);
                    if (sl == null) continue;
                    if (deletedIdSet.contains(sl.optLong("user_weapon_symbol_id", 0))) {
                        sl.put("user_weapon_symbol_id", 0);
                        changed = true;
                    }
                    if (deletedIdSet.contains(sl.optLong("user_soul_symbol_id", 0))) {
                        sl.put("user_soul_symbol_id", 0);
                        changed = true;
                    }
                }
            }
            if (changed) {
                recomputePartyStrength(p, save);
                updatedParties.put(p);
            }
        }

        Map<String, Integer> lendElemMap = new HashMap<String, Integer>();
        lendElemMap.put("fire", 1); lendElemMap.put("water", 2); lendElemMap.put("air", 3); lendElemMap.put("earth", 4);
        lendElemMap.put("all", 5); lendElemMap.put("event", 6); lendElemMap.put("raid", 7); lendElemMap.put("ant", 8);
        JSONObject lendSet = save.optJSONObject("lend_character_set");
        JSONArray updatedLends = new JSONArray();
        if (lendSet != null) {
            Iterator<String> lit = lendSet.keys();
            while (lit.hasNext()) {
                String lk = lit.next();
                JSONObject lv = lendSet.optJSONObject(lk);
                if (lv == null) continue;
                boolean lchg = false;
                if (deletedIdSet.contains(lv.optLong("user_weapon_symbol_id", 0))) {
                    lv.put("user_weapon_symbol_id", 0); lchg = true;
                }
                if (deletedIdSet.contains(lv.optLong("user_soul_symbol_id", 0))) {
                    lv.put("user_soul_symbol_id", 0); lchg = true;
                }
                if (lchg && lendElemMap.containsKey(lk)) {
                    updatedLends.put(new JSONObject().put("element", lendElemMap.get(lk)).put("lend_element_character", lv));
                }
            }
        }

        persistSaveLocked();
        return coreResponse(new JSONObject(), req,
                new JSONObject().put("after_item_list", updatedItems)
                        .put("party_list", updatedParties)
                        .put("lend_character_list", updatedLends),
                new JSONObject().put("after_item_list", insertedItems),
                new JSONObject().put("user_symbol_id_list", deletedIds));
    }

    // ---- In-Game Info WebView Settings & Archive Controls ----

    public JSONObject getWebSettingsState() throws JSONException {
        synchronized (saveLock) {
            return buildWebStateLocked(saveData);
        }
    }

    public JSONObject handleWebSettingsAction(JSONObject req) throws Exception {
        synchronized (saveLock) {
            String action = req != null ? req.optString("action", "") : "";
            if ("set_toggles".equals(action)) {
                if (req.has("all_encyclopedia")) {
                    saveData.put("opt_all_encyclopedia", req.optBoolean("all_encyclopedia", false));
                }
                if (req.has("all_story")) {
                    saveData.put("opt_all_story", req.optBoolean("all_story", false));
                }
                persistSaveLocked();
                return buildWebStateLocked(saveData);
            }
            if ("reset_starter".equals(action)) {
                String txt = StorageBackend.IO.readBundledText(storage, "starter_save.json");
                if (txt == null || txt.length() <= 2) throw new IOException("Missing starter_save.json");
                JSONObject fresh = new JSONObject(txt);
                fresh.put("profile_id", 100000000L + rng.nextInt(899999999));
                fresh.put("save_mode", "starter");
                fresh.put("opt_all_encyclopedia", false);
                fresh.put("opt_all_story", false);
                saveData = fresh;
                activeQuestBattleId = 0L;
                activeQuestId = 0L;
                persistSaveLocked();
                storage.clearLocalClientAuth();
                storage.logInfo("Reset to fresh starter archive: pid=" + fresh.optLong("profile_id"));
                return buildWebStateLocked(saveData);
            }
            if ("load_veteran".equals(action)) {
                String txt = StorageBackend.IO.readBundledText(storage, "save_data.json");
                if (txt == null || txt.length() <= 2) throw new IOException("Missing save_data.json");
                boolean prevEnc = saveData.optBoolean("opt_all_encyclopedia", false);
                boolean prevStory = saveData.optBoolean("opt_all_story", false);
                JSONObject vet = new JSONObject(txt);
                vet.put("save_mode", "veteran");
                vet.put("opt_all_encyclopedia", prevEnc);
                vet.put("opt_all_story", prevStory);
                saveData = vet;
                activeQuestBattleId = 0L;
                activeQuestId = 0L;
                persistSaveLocked();
                storage.logInfo("Loaded veteran archive: chars=" + optArray(vet, "char_list").length());
                return buildWebStateLocked(saveData);
            }
            return new JSONObject().put("ok", false);
        }
    }

    private JSONObject buildWebStateLocked(JSONObject save) throws JSONException {
        boolean allEnc = save.optBoolean("opt_all_encyclopedia", false);
        boolean allStory = save.optBoolean("opt_all_story", false);
        int clearedQuests = 0;
        JSONArray ql = optArray(save, "quest_list");
        for (int i = 0; i < ql.length(); i++) {
            JSONObject q = ql.optJSONObject(i);
            if (q != null && (q.optInt("state", 0) >= 4 || q.optInt("clear_count", 0) > 0)) clearedQuests++;
        }
        return new JSONObject()
                .put("ok", true)
                .put("save_mode", save.optString("save_mode", "starter"))
                .put("name", save.optString("name", "イドラ"))
                .put("profile_id", save.optLong("profile_id", 0))
                .put("rank", save.optInt("rank", 1))
                .put("owned_chars", optArray(save, "char_list").length())
                .put("cleared_quests", clearedQuests)
                .put("cleared_chapters", optArray(save, "clear_chapter_id_list").length())
                .put("all_encyclopedia", allEnc)
                .put("all_story", allStory)
                .put("raw_known_chars", optArray(save, "known_character_id_list").length())
                .put("eff_known_chars", effectiveKnownChars(save).length())
                .put("eff_known_syms", effectiveKnownSymbols(save).length());
    }

    // ---- Non-Destructive Effective Views for Full Encyclopedia & Full Story Switches ----

    private JSONArray effectiveKnownChars(JSONObject save) {
        if (save.optBoolean("opt_all_encyclopedia", false) && questMaster != null) {
            JSONArray all = questMaster.optJSONArray("all_known_chars");
            if (all != null && all.length() > 0) return all;
        }
        return optArray(save, "known_character_id_list");
    }

    private JSONArray effectiveKnownSymbols(JSONObject save) {
        if (save.optBoolean("opt_all_encyclopedia", false) && questMaster != null) {
            JSONArray all = questMaster.optJSONArray("all_known_symbols");
            if (all != null && all.length() > 0) return all;
        }
        return optArray(save, "known_symbol_id_list");
    }

    private JSONArray effectiveQuestList(JSONObject save) throws JSONException {
        if (save.optBoolean("opt_all_story", false) && questMaster != null) {
            if (cachedAllClearedQuests == null) {
                JSONArray ids = questMaster.optJSONArray("all_quest_ids");
                JSONArray built = new JSONArray();
                JSONArray missions = new JSONArray("[1,2,3]");
                if (ids != null) {
                    for (int i = 0; i < ids.length(); i++) {
                        built.put(new JSONObject()
                                .put("quest_id", ids.optLong(i))
                                .put("state", 4)
                                .put("clear_count", 1)
                                .put("end_date", 0)
                                .put("clear_mission_list", missions)
                                .put("used_ranking_available", false));
                    }
                }
                cachedAllClearedQuests = built;
            }
            return cachedAllClearedQuests;
        }
        return optArray(save, "quest_list");
    }

    private JSONArray effectiveClearChapters(JSONObject save) {
        if (save.optBoolean("opt_all_story", false) && questMaster != null) {
            JSONArray all = questMaster.optJSONArray("all_chapters");
            if (all != null && all.length() > 0) return all;
        }
        return optArray(save, "clear_chapter_id_list");
    }

    private JSONArray effectiveReadScenarios(JSONObject save) {
        if (save.optBoolean("opt_all_story", false) && questMaster != null) {
            JSONArray all = questMaster.optJSONArray("all_scenarios");
            if (all != null && all.length() > 0) return all;
        }
        return optArray(save, "read_scenario_id_list");
    }

    // ---- Official EP1/EP2 Story Quest Progression & Battle Engine ----

    private JSONObject handleQuestRead(JSONObject req, JSONObject save, long now) throws JSONException {
        long qid = req.optLong("quest_id", 0);
        JSONArray fcbOut = new JSONArray();
        JSONArray unlockedQuests = new JSONArray();
        JSONArray newQuestIds = new JSONArray();
        JSONArray newRelIds = new JSONArray();
        JSONArray updItems = new JSONArray();
        JSONArray insItems = new JSONArray();
        long[] clearedChap = new long[]{0L};

        JSONObject qinfo = completeQuestAndUnlock(save, qid, fcbOut, unlockedQuests, newQuestIds, newRelIds, updItems, insItems, clearedChap);
        persistSaveLocked();

        JSONObject r = new JSONObject()
                .put("first_clear_bonus_item_list", fcbOut)
                .put("after_quest_data", qinfo)
                .put("new_quest_id_list", newQuestIds)
                .put("potentialup_character_id", 0);
        JSONObject upd = new JSONObject()
                .put("quest_info", qinfo)
                .put("item_list", updItems)
                .put("character_list", new JSONArray());
        JSONObject ins = new JSONObject()
                .put("quest_list", unlockedQuests)
                .put("release_id_list", newRelIds)
                .put("chapter_id", clearedChap[0])
                .put("quest_event_id_list", new JSONArray())
                .put("item_list", insItems)
                .put("symbol_list", new JSONArray())
                .put("character_list", new JSONArray())
                .put("character_base_list", new JSONArray())
                .put("known_character_id_list", new JSONArray())
                .put("known_symbol_id_list", new JSONArray())
                .put("idomag_list", new JSONArray());
        return coreResponse(r, req, upd, ins, null);
    }

    private JSONObject handleQuestStart(JSONObject req, JSONObject save, long now) throws JSONException {
        long qid = req.optLong("quest_id", activeQuestId > 0 ? activeQuestId : 11010200L);
        int partyNo = req.optInt("party_no", save.optInt("using_party_number_quest", 1));
        save.put("using_party_number_quest", partyNo);
        long bid = nextQuestBattleId++;
        activeQuestBattleId = bid;
        activeQuestId = qid;
        activeQuestPartyNo = partyNo;

        JSONObject qMeta = getQuestMeta(qid);
        int lv = qMeta != null ? Math.max(1, qMeta.optInt("l", 1)) : 1;
        int chap = qMeta != null ? qMeta.optInt("c", 1101) : 1101;

        JSONArray mobs = questMaster != null ? questMaster.optJSONArray("mob_enemies") : null;
        JSONArray fields = questMaster != null ? questMaster.optJSONArray("battle_fields") : null;
        int fieldId = (fields != null && fields.length() > 0) ? fields.optInt(Math.abs(chap) % fields.length(), 1) : 1;
        int waveCount = (lv <= 2) ? 1 : 2;

        JSONArray waves = new JSONArray();
        int uidSeq = 1;
        for (int w = 0; w < waveCount; w++) {
            boolean isLast = (w == waveCount - 1);
            int enemyCount = (lv <= 2) ? 2 : 3;
            JSONArray enemies = new JSONArray();
            for (int e = 0; e < enemyCount; e++) {
                long eid = (mobs != null && mobs.length() > 0)
                        ? mobs.optLong((int) ((Math.abs(qid) + w * 3 + e) % mobs.length()), 30000100L)
                        : 30000100L;
                enemies.put(new JSONObject()
                        .put("enemy_uid", uidSeq++)
                        .put("enemy_id", eid)
                        .put("enemy_level", lv)
                        .put("enemy_ai", 30000001)
                        .put("weapon_symbol", 0)
                        .put("soul_symbol", 0)
                        .put("boss_flg", isLast && e == 0)
                        .put("normal_drop", new JSONArray())
                        .put("extra_drop", new JSONArray())
                        .put("factor_id_list", new JSONArray()));
            }
            waves.put(new JSONObject()
                    .put("battle_field", fieldId)
                    .put("bgm", 0)
                    .put("enemy_pos_pattern", enemyCount <= 2 ? 1 : 2)
                    .put("team_ai", 30000001)
                    .put("win_conditions", new JSONArray("[1]"))
                    .put("enemy_list", enemies)
                    .put("back_enemy_list", new JSONArray())
                    .put("idomag_list", new JSONArray())
                    .put("initial_army", 0)
                    .put("main_core_character_id", 0));
        }

        JSONObject rep = new JSONObject()
                .put("battle_id", bid)
                .put("battle_wave", waves)
                .put("last_play_quest_id_list", new JSONArray().put(qid))
                .put("continue_key", 1)
                .put("using_party_number_quest", partyNo);
        JSONObject upd = new JSONObject()
                .put("user_data", buildUserDataObj(save, now))
                .put("item_list", new JSONArray());
        return coreResponse(rep, req, upd, new JSONObject().put("quest_event_id_list", new JSONArray()), null);
    }

    private JSONObject handleQuestIdolaStart(JSONObject req, JSONObject save, long now) throws JSONException {
        long qid = req.optLong("quest_id", activeQuestId > 0 ? activeQuestId : 11010700L);
        int partyNo = req.optInt("party_no", save.optInt("using_party_number_quest", 1));
        save.put("using_party_number_quest", partyNo);
        long bid = nextQuestBattleId++;
        activeQuestBattleId = bid;
        activeQuestId = qid;
        activeQuestPartyNo = partyNo;

        JSONObject qMeta = getQuestMeta(qid);
        int lv = qMeta != null ? Math.max(1, qMeta.optInt("l", 7)) : 7;
        JSONObject tpl = null;
        if (idolaMap != null) {
            Iterator<String> it = idolaMap.keys();
            if (it.hasNext()) tpl = idolaMap.optJSONObject(it.next());
        }
        long mainCid = tpl != null ? tpl.optLong("main", 50000100L) : 50000100L;
        long lawCid = tpl != null ? tpl.optLong("law", 50000110L) : 50000110L;
        long chaosCid = tpl != null ? tpl.optLong("chaos", 50000120L) : 50000120L;
        int mElem = tpl != null ? Math.max(1, tpl.optInt("elem", 1)) : 1;
        int mhp = Math.max(6000, lv * 5000);
        int shp = Math.max(2500, lv * 2000);
        int atk = Math.max(90, lv * 18);

        JSONObject di = new JSONObject()
                .put("level", lv)
                .put("idola_rank", Math.min(10, Math.max(1, lv / 10 + 1)))
                .put("teamAI", tpl != null ? tpl.optLong("team_ai", 30000001L) : 30000001L)
                .put("battle_field_id", 1)
                .put("main_core_character_id", mainCid)
                .put("main_core_param", makeCore(mainCid, mElem, mhp, atk, tpl != null ? tpl.optJSONArray("main_skills") : null))
                .put("sub_law_core_param", makeCore(lawCid, 1, shp, (int) (atk * 0.8), tpl != null ? tpl.optJSONArray("law_skills") : null))
                .put("sub_chaos_core_param", makeCore(chaosCid, 2, shp, (int) (atk * 0.8), tpl != null ? tpl.optJSONArray("chaos_skills") : null));

        JSONObject rep = new JSONObject()
                .put("battle_id", bid)
                .put("battle_wave", new JSONArray())
                .put("last_play_quest_id_list", new JSONArray().put(qid))
                .put("battle_idola_data", di)
                .put("continue_key", 1);
        JSONObject upd = new JSONObject()
                .put("user_data", buildUserDataObj(save, now))
                .put("item_list", new JSONArray());
        return coreResponse(rep, req, upd, new JSONObject().put("quest_event_id_list", new JSONArray()), null);
    }

    private JSONObject handleQuestFinish(JSONObject req, JSONObject save, long now) throws JSONException {
        long qid = activeQuestId;
        if (qid <= 0) qid = req.optLong("quest_id", 11010200L);
        activeQuestBattleId = 0L;
        activeQuestId = 0L;

        JSONObject qMeta = getQuestMeta(qid);
        int lv = qMeta != null ? Math.max(1, qMeta.optInt("l", 1)) : 1;

        JSONArray fcbOut = new JSONArray();
        JSONArray unlockedQuests = new JSONArray();
        JSONArray newQuestIds = new JSONArray();
        JSONArray newRelIds = new JSONArray();
        JSONArray updItems = new JSONArray();
        JSONArray insItems = new JSONArray();
        long[] clearedChap = new long[]{0L};

        JSONObject qinfo = completeQuestAndUnlock(save, qid, fcbOut, unlockedQuests, newQuestIds, newRelIds, updItems, insItems, clearedChap);

        // Award player EXP & smooth rank progression (Rank 1 -> 200)
        int rank = save.optInt("rank", 1);
        long exp = save.optLong("exp", 0) + 150L + lv * 30L;
        long sumExp = save.optLong("sum_exp", 0) + 150L + lv * 30L;
        while (rank < 200) {
            long need = 200L + (long) rank * 120L;
            if (exp >= need) {
                exp -= need;
                rank++;
            } else {
                break;
            }
        }
        save.put("rank", rank);
        save.put("exp", exp);
        save.put("sum_exp", sumExp);
        save.put("money", save.optLong("money", 0) + 3000L + lv * 200L);

        // Award character EXP to active party members so players organically level up during EP1/EP2!
        JSONArray updChars = new JSONArray();
        Set<Long> partyUids = collectPartyCharUids(save, activeQuestPartyNo);
        JSONArray allChars = optArray(save, "char_list");
        for (int i = 0; i < allChars.length(); i++) {
            JSONObject c = allChars.optJSONObject(i);
            if (c == null || !partyUids.contains(c.optLong("id", 0))) continue;
            int clv = c.optInt("level", 1);
            int maxLv = Math.max(60, c.optInt("rarelity", 5) * 16);
            long cexp = c.optLong("exp", 0) + 250L + lv * 60L;
            long ctot = c.optLong("total_exp", 0) + 250L + lv * 60L;
            while (clv < maxLv) {
                long cneed = 150L + (long) clv * 90L;
                if (cexp >= cneed) {
                    cexp -= cneed;
                    clv++;
                } else {
                    break;
                }
            }
            c.put("level", clv).put("exp", cexp).put("total_exp", ctot);
            updChars.put(c);
        }

        persistSaveLocked();

        JSONArray updQuestArr = new JSONArray().put(qinfo);
        JSONObject rep = new JSONObject()
                .put("user_profile", buildUserProfileObj(save, now))
                .put("clear_mission_list", new JSONArray("[1,2,3]"))
                .put("is_complete_mission_set", true)
                .put("drop_item_list", new JSONArray())
                .put("first_clear_bonus_item_list", fcbOut)
                .put("boost_item_list", new JSONArray())
                .put("bond_reward_list", new JSONArray())
                .put("potentialup_character_id", 0)
                .put("after_quest_data", qinfo)
                .put("new_quest_id_list", newQuestIds)
                .put("character_get_bond_point_list", new JSONArray())
                .put("support_character_get_bond_point", JSONObject.NULL)
                .put("support_user_data", JSONObject.NULL)
                .put("is_restartable", true)
                .put("idomag_meter_consume_result", new JSONArray())
                .put("bulk_start_boost_count", 0)
                .put("first_time_tower_reward_item", JSONObject.NULL)
                .put("tower_reward_item", JSONObject.NULL);

        JSONObject upd = new JSONObject()
                .put("user_data", buildUserDataObj(save, now))
                .put("character_list", updChars)
                .put("character_base_list", new JSONArray())
                .put("quest_list", updQuestArr)
                .put("battle_id", 0)
                .put("item_list", updItems)
                .put("tower_info", new JSONObject("{\"tower_uid\":0,\"highest_arrival_floor\":0,\"arrival_floor\":0,\"new_record\":false}"));

        JSONObject ins = new JSONObject()
                .put("quest_list", unlockedQuests)
                .put("release_id_list", newRelIds)
                .put("chapter_id", clearedChap[0])
                .put("quest_event_id_list", new JSONArray())
                .put("item_list", insItems)
                .put("symbol_list", new JSONArray())
                .put("character_list", new JSONArray())
                .put("character_base_list", new JSONArray())
                .put("known_character_id_list", new JSONArray())
                .put("known_symbol_id_list", new JSONArray())
                .put("idomag_list", new JSONArray());

        return coreResponse(rep, req, upd, ins, null);
    }

    private JSONObject handleQuestSupportList(JSONObject req, JSONObject save, long now) throws JSONException {
        // Offline support guests covering Fire/Water/Wind/Earth so players always have friends to pick
        long[][] presets = new long[][] {
            {10000701L, 1L, 800001L}, // Rosalinde (Fire)
            {10000201L, 2L, 800002L}, // Stella (Water)
            {10001802L, 3L, 800003L}, // Jasper (Wind)
            {10000300L, 4L, 800004L}, // Earth support
            {10000100L, 1L, 800005L}  // Yuri
        };
        String[] sNames = {"白羊騎士団", "ステラ支援", "ジャスパー支援", "旅団フレンド", "ユリィ支援"};
        int supLv = Math.min(80, Math.max(10, save.optInt("rank", 1) + 15));
        JSONArray supList = new JSONArray();
        for (int i = 0; i < presets.length; i++) {
            long cid = presets[i][0];
            int elem = (int) presets[i][1];
            long pid = presets[i][2];
            JSONObject ch = makeStarterPreviewChar(95000L + i, cid, elem, 5, now);
            ch.put("level", supLv);
            JSONObject u = new JSONObject()
                    .put("profile_id", pid)
                    .put("name", sNames[i])
                    .put("rank", Math.min(200, supLv))
                    .put("follow_state", 0)
                    .put("last_login_at", now)
                    .put("avator_character_id", cid / 100L)
                    .put("profile_comment", "Offline Support")
                    .put("character", ch)
                    .put("weapon_symbol", JSONObject.NULL)
                    .put("soul_symbol", JSONObject.NULL)
                    .put("element", elem);
            supList.put(u);
        }
        return coreResponse(new JSONObject().put("support_user_list", supList).put("last_lottery_at", now), req);
    }

    private JSONObject completeQuestAndUnlock(JSONObject save, long qid,
            JSONArray outFcb, JSONArray outUnlockedQuests, JSONArray outNewQuestIds,
            JSONArray outReleaseIds, JSONArray outUpdItems, JSONArray outInsItems,
            long[] outClearedChapter) throws JSONException {
        JSONArray qList = save.optJSONArray("quest_list");
        if (qList == null) { qList = new JSONArray(); save.put("quest_list", qList); }

        Map<Long, JSONObject> qMap = new HashMap<Long, JSONObject>();
        for (int i = 0; i < qList.length(); i++) {
            JSONObject q = qList.optJSONObject(i);
            if (q != null) qMap.put(q.optLong("quest_id", 0), q);
        }

        JSONObject cur = qMap.get(qid);
        int prevClear = cur != null ? cur.optInt("clear_count", 0) : 0;
        if (cur == null) {
            cur = new JSONObject()
                    .put("quest_id", qid).put("state", 4).put("clear_count", 1)
                    .put("end_date", 0).put("clear_mission_list", new JSONArray("[1,2,3]"))
                    .put("used_ranking_available", false);
            qList.put(cur);
            qMap.put(qid, cur);
        } else {
            cur.put("state", 4).put("clear_count", prevClear + 1)
                    .put("clear_mission_list", new JSONArray("[1,2,3]"));
        }

        JSONObject meta = getQuestMeta(qid);
        if (prevClear == 0) {
            // Award first-clear bonus (default 100 Free Star Diamonds)
            Map<Long, long[]> rewardDeltas = new LinkedHashMap<Long, long[]>();
            JSONArray fbs = meta != null ? meta.optJSONArray("fb") : null;
            if (fbs != null && fbs.length() > 0) {
                for (int i = 0; i < fbs.length(); i++) {
                    JSONArray pair = fbs.optJSONArray(i);
                    if (pair == null || pair.length() < 2) continue;
                    long iid = pair.optLong(0, 0);
                    long num = pair.optLong(1, 0);
                    if (iid <= 0 || num <= 0) continue;
                    long cat = iid >= 100000000L ? iid / 100000000L : 6L;
                    rewardDeltas.put(iid, new long[]{cat, num});
                    outFcb.put(new JSONObject().put("category", cat).put("item_id", iid).put("num", num).put("parameter", 0).put("drop_type", 0));
                    if (iid == 100000002L) save.put("free_stone", save.optLong("free_stone", 0) + num);
                }
            } else {
                rewardDeltas.put(100000002L, new long[]{1L, 100L});
                outFcb.put(new JSONObject().put("category", 1).put("item_id", 100000002L).put("num", 100).put("parameter", 0).put("drop_type", 0));
                save.put("free_stone", save.optLong("free_stone", 0) + 100L);
            }
            creditItems(save, rewardDeltas, outUpdItems, outInsItems);
        }

        if (meta != null) {
            // Record read scenario event IDs
            JSONArray evs = meta.optJSONArray("e");
            if (evs != null) {
                for (int i = 0; i < evs.length(); i++) {
                    addUniqueLong(save, "read_scenario_id_list", evs.optLong(i, 0), null);
                }
            }
            // Record system release flags
            JSONArray fns = meta.optJSONArray("f");
            if (fns != null) {
                for (int i = 0; i < fns.length(); i++) {
                    addUniqueLong(save, "release_id_list", fns.optLong(i, 0), outReleaseIds);
                }
            }
            // Check chapter completion!
            long cc = meta.optLong("cc", 0);
            if (cc > 0) {
                addUniqueLong(save, "clear_chapter_id_list", cc, null);
                outClearedChapter[0] = cc;
            }
            // Unlock ALL next child quests whose prerequisites are now cleared!
            JSONArray nexts = meta.optJSONArray("n");
            if (nexts != null) {
                for (int i = 0; i < nexts.length(); i++) {
                    long childId = nexts.optLong(i, 0);
                    if (childId <= 0 || qMap.containsKey(childId)) continue;
                    JSONObject cMeta = getQuestMeta(childId);
                    boolean ready = true;
                    if (cMeta != null && cMeta.optJSONArray("r") != null) {
                        JSONArray reqs = cMeta.optJSONArray("r");
                        for (int k = 0; k < reqs.length(); k++) {
                            long pre = reqs.optLong(k, 0);
                            if (pre <= 100) continue;
                            JSONObject pq = qMap.get(pre);
                            if (pq == null || (pq.optInt("state", 0) < 3 && pq.optInt("clear_count", 0) <= 0)) {
                                ready = false;
                                break;
                            }
                        }
                    }
                    if (ready) {
                        JSONObject newQ = new JSONObject()
                                .put("quest_id", childId)
                                .put("state", 2)
                                .put("clear_count", 0)
                                .put("end_date", 0)
                                .put("clear_mission_list", new JSONArray())
                                .put("used_ranking_available", false);
                        qList.put(newQ);
                        qMap.put(childId, newQ);
                        outUnlockedQuests.put(newQ);
                        outNewQuestIds.put(childId);
                    }
                }
            }
        }
        return cur;
    }

    private JSONObject getQuestMeta(long qid) {
        if (questMaster == null) return null;
        JSONObject qMap = questMaster.optJSONObject("quests");
        return qMap != null ? qMap.optJSONObject(String.valueOf(qid)) : null;
    }

    private JSONObject makeStarterPreviewChar(long uid, long charId, int elem, int rar, long now) throws JSONException {
        int sv = 2400 + rar * 450;
        return new JSONObject()
                .put("id", uid).put("char_id", charId).put("rarelity", rar).put("level", 1)
                .put("exp", 0).put("total_exp", 0).put("potential", 0).put("ability", 1)
                .put("element", elem).put("is_lock", false).put("is_new", true).put("created_at", now)
                .put("strength_value_list", new JSONArray().put(sv).put(sv).put(sv))
                .put("special_strength_value_list", new JSONArray()).put("boost_level", 0);
    }

    private long findOwnedCharacterUid(JSONObject save, long charId) {
        JSONArray chars = optArray(save, "char_list");
        for (int i = 0; i < chars.length(); i++) {
            JSONObject c = chars.optJSONObject(i);
            if (c != null && c.optLong("char_id", 0) == charId) return c.optLong("id", 0);
        }
        return 0L;
    }

    private long ensureOwnedCharacter(JSONObject save, long charId, int elem, int rar, int lv, long now,
            JSONArray outChars, JSONArray outBases, JSONArray outKnown) throws JSONException {
        JSONArray chars = save.optJSONArray("char_list");
        if (chars == null) { chars = new JSONArray(); save.put("char_list", chars); }
        long existing = findOwnedCharacterUid(save, charId);
        long baseId = charId > 1000000L ? charId / 100L : charId;
        ensureCharBaseExists(save, baseId, outBases);
        addUniqueLong(save, "known_character_id_list", charId, outKnown);
        if (existing > 0) {
            if (outChars != null) {
                for (int i = 0; i < chars.length(); i++) {
                    JSONObject c = chars.optJSONObject(i);
                    if (c != null && c.optLong("id", 0) == existing) { outChars.put(c); break; }
                }
            }
            return existing;
        }
        long nextUid = 1000L;
        for (int i = 0; i < chars.length(); i++) {
            JSONObject c = chars.optJSONObject(i);
            if (c != null) nextUid = Math.max(nextUid, c.optLong("id", 0));
        }
        nextUid++;
        JSONObject nc = makeStarterPreviewChar(nextUid, charId, elem, rar, now);
        nc.put("level", lv);
        chars.put(nc);
        if (outChars != null) outChars.put(nc);
        return nextUid;
    }

    private void ensureCharBaseExists(JSONObject save, long charBaseId, JSONArray outBases) throws JSONException {
        if (charBaseId <= 0) return;
        JSONArray bases = save.optJSONArray("character_base_list");
        if (bases == null) { bases = new JSONArray(); save.put("character_base_list", bases); }
        for (int i = 0; i < bases.length(); i++) {
            JSONObject b = bases.optJSONObject(i);
            if (b != null && b.optLong("character_base_id", 0) == charBaseId) return;
        }
        JSONObject nb = new JSONObject()
                .put("character_base_id", charBaseId).put("bond", 1).put("bond_point", 0)
                .put("total_bond_point", 0).put("evolution", 0).put("is_got_character", true)
                .put("destiny_bonus_level", 0).put("destiny_bonus_status", 0)
                .put("destiny_bonus_character1_id", 0).put("destiny_bonus_character2_id", 0)
                .put("boost_level_neutral", 0).put("boost_level_law", 0).put("boost_level_chaos", 0);
        bases.put(nb);
        if (outBases != null) outBases.put(nb);
    }

    private JSONObject swapOrEnsureProtagonist(JSONObject save, int gender, long now) throws JSONException {
        long targetCid = (gender == 2) ? 10010100L : 10010000L;
        long targetBase = targetCid / 100L;
        JSONArray chars = save.optJSONArray("char_list");
        if (chars == null) { chars = new JSONArray(); save.put("char_list", chars); }
        JSONObject found = null;
        for (int i = 0; i < chars.length(); i++) {
            JSONObject c = chars.optJSONObject(i);
            if (c == null) continue;
            long cid = c.optLong("char_id", 0L);
            if (cid == 10010000L || cid == 10010100L) {
                c.put("char_id", targetCid);
                found = c;
                break;
            }
        }
        if (found == null) {
            long uid = ensureOwnedCharacter(save, targetCid, 1, 5, 1, now, null, null, null);
            for (int i = 0; i < chars.length(); i++) {
                JSONObject c = chars.optJSONObject(i);
                if (c != null && c.optLong("id", 0L) == uid) { found = c; break; }
            }
        }
        ensureCharBaseExists(save, targetBase, null);
        addUniqueLong(save, "known_character_id_list", targetCid, null);
        return found != null ? found : makeStarterPreviewChar(1001L, targetCid, 1, 5, now);
    }

    private void ensureStarterParty(JSONObject save, long[] lawPicks, long[] chaosPicks) throws JSONException {
        long firstLaw = (lawPicks != null && lawPicks.length > 0) ? lawPicks[0] : 0L;
        JSONArray parties = save.optJSONArray("party_list");
        if (parties == null || parties.length() == 0) {
            parties = defaultPartyList(firstLaw);
            save.put("party_list", parties);
        }
        JSONObject p0 = parties.optJSONObject(0);
        if (p0 == null) return;
        JSONArray law = p0.optJSONArray("law");
        if (law != null && lawPicks != null) {
            int idx = 0;
            for (long u : lawPicks) {
                if (u <= 0 || idx >= law.length()) continue;
                JSONObject sl = law.optJSONObject(idx);
                if (sl != null) sl.put("user_character_id", u);
                idx++;
            }
        }
        JSONArray chaos = p0.optJSONArray("chaos");
        if (chaos != null && chaosPicks != null) {
            int idx = 0;
            for (long u : chaosPicks) {
                if (u <= 0 || idx >= chaos.length()) continue;
                JSONObject sl = chaos.optJSONObject(idx);
                if (sl != null) sl.put("user_character_id", u);
                idx++;
            }
        }
        recomputePartyStrength(p0, save);
    }

    private void addUniqueLong(JSONObject save, String key, long val, JSONArray outAdded) throws JSONException {
        if (val <= 0) return;
        JSONArray arr = save.optJSONArray(key);
        if (arr == null) { arr = new JSONArray(); save.put(key, arr); }
        for (int i = 0; i < arr.length(); i++) {
            if (arr.optLong(i, 0) == val) return;
        }
        arr.put(val);
        if (outAdded != null) outAdded.put(val);
    }

    private Set<Long> collectPartyCharUids(JSONObject save, int partyNo) {
        Set<Long> set = new HashSet<Long>();
        JSONArray parties = optArray(save, "party_list");
        for (int i = 0; i < parties.length(); i++) {
            JSONObject p = parties.optJSONObject(i);
            if (p == null || p.optInt("party_number", -1) != partyNo) continue;
            String[] sks = {"law", "chaos"};
            for (String sk : sks) {
                JSONArray sls = p.optJSONArray(sk);
                if (sls == null) continue;
                for (int j = 0; j < sls.length(); j++) {
                    JSONObject sl = sls.optJSONObject(j);
                    if (sl != null && sl.optLong("user_character_id", 0) > 0) {
                        set.add(sl.optLong("user_character_id"));
                    }
                }
            }
            break;
        }
        return set;
    }

    private JSONObject buildUserDataObj(JSONObject save, long now) throws JSONException {
        return new JSONObject()
                .put("profile_id", save.optLong("profile_id", 100000001))
                .put("name", save.optString("name", "イドラ"))
                .put("rank", save.optInt("rank", 1))
                .put("birth_month", save.optInt("birth_month", 1))
                .put("birth_day", save.optInt("birth_day", 1))
                .put("exp", save.optLong("exp", 0))
                .put("sum_exp", save.optLong("sum_exp", 0))
                .put("stamina", save.optInt("stamina", 100))
                .put("stamina_last_change_time", now)
                .put("raid_stamina", save.optInt("raid_stamina", 5))
                .put("raid_stamina_last_change_time", now)
                .put("ant_stamina", save.optInt("ant_stamina", 5))
                .put("ant_recovery_count", save.optInt("ant_recovery_count", 0))
                .put("avator_character_id", save.optLong("avator_character_id", 100100))
                .put("first_favorite_user_character_id", save.optLong("first_favorite_user_character_id", 1001))
                .put("second_favorite_user_character_id", save.optLong("second_favorite_user_character_id", 0))
                .put("profile_comment", save.optString("profile_comment", ""))
                .put("character_box_expansion_purchase_count", save.optInt("character_box_expansion_purchase_count", 60))
                .put("symbol_box_expansion_purchase_count", save.optInt("symbol_box_expansion_purchase_count", 60))
                .put("idomag_box_expansion_purchase_count", save.optInt("idomag_box_expansion_purchase_count", 10));
    }

    private JSONObject buildUserProfileObj(JSONObject save, long now) throws JSONException {
        return new JSONObject()
                .put("profile_id", save.optLong("profile_id", 100000001))
                .put("name", save.optString("name", "イドラ"))
                .put("birth_month", save.optInt("birth_month", 1))
                .put("birth_day", save.optInt("birth_day", 1))
                .put("gender", save.optInt("gender", 1))
                .put("element", save.optInt("element", 1))
                .put("rank", save.optInt("rank", 1))
                .put("avator_character_id", save.optLong("avator_character_id", 100100))
                .put("first_favorite_user_character_id", save.optLong("first_favorite_user_character_id", 1001))
                .put("second_favorite_user_character_id", save.optLong("second_favorite_user_character_id", 0))
                .put("profile_comment", save.optString("profile_comment", ""))
                .put("last_login_at", now)
                .put("follow_count", 0)
                .put("follower_count", 0)
                .put("participating_guild_list", new JSONArray());
    }

    private static JSONArray optArray(JSONObject obj, String key) {
        JSONArray arr = obj != null ? obj.optJSONArray(key) : null;
        return arr != null ? arr : new JSONArray();
    }

    private static JSONArray toLongArray(JSONArray src, String fallbackJson) throws JSONException {
        if (src == null) return new JSONArray(fallbackJson);
        JSONArray out = new JSONArray();
        for (int i = 0; i < src.length(); i++) out.put(src.optLong(i, 0));
        return out;
    }

    private static List<Long> extractNonZeroLongs(JSONArray arr) {
        List<Long> out = new ArrayList<Long>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                long v = arr.optLong(i, 0);
                if (v != 0) out.add(v);
            }
        }
        return out;
    }
}
