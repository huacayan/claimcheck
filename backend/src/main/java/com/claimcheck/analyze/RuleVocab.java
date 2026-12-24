package com.claimcheck.analyze;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 抽取规则用到的词表 / 句式配置，全部来自 {@code classpath:rules/vocab.json}。
 * 想加一个技术名词、一种数量名词或一个角色词，改 JSON 就行，不用动 Java 代码。
 */
public final class RuleVocab {

    /** 技术名词 → 识别正则（组 1 = 可选主版本号） */
    public final Map<String, Pattern> tech = new LinkedHashMap<>();
    /** 数量名词：noun → 文档里可能的叫法（长的排前面） */
    public final Map<String, List<String>> dataNouns = new LinkedHashMap<>();
    /** 数量名词的匹配正则（由 dataNouns 拼出来，组 5 = 名词原文） */
    public final Pattern dataNounPattern;
    /** 数量名词原文 → noun */
    public final Map<String, String> nounOfWord = new LinkedHashMap<>();
    public final Set<String> roleHints = new LinkedHashSet<>();
    public final Set<String> roleStop = new LinkedHashSet<>();
    public final List<String> roleSuffixes = new ArrayList<>();
    public final Set<String> externalFiles = new LinkedHashSet<>();
    public final Set<String> ignoreExts = new LinkedHashSet<>();
    public final List<String> errors = new ArrayList<>();

    private static final RuleVocab INSTANCE = load();

    public static RuleVocab get() {
        return INSTANCE;
    }

    private RuleVocab() {
        this.dataNounPattern = Pattern.compile("(.+)");
    }

    private RuleVocab(JsonObject o, List<String> errors) {
        this.errors.addAll(errors);
        JsonObject techObj = obj(o, "tech");
        for (Map.Entry<String, JsonElement> e : techObj.entrySet()) {
            try {
                tech.put(e.getKey(), Pattern.compile(e.getValue().getAsString()));
            } catch (Exception ex) {
                errors.add("tech." + e.getKey() + " 正则编译失败：" + ex.getMessage());
            }
        }
        JsonObject nouns = obj(o, "dataNouns");
        for (Map.Entry<String, JsonElement> e : nouns.entrySet()) {
            List<String> words = new ArrayList<>();
            for (JsonElement w : e.getValue().getAsJsonArray()) words.add(w.getAsString());
            dataNouns.put(e.getKey(), words);
            for (String w : words) nounOfWord.put(w, e.getKey());
        }
        // 长的词排前面，避免「猫」先匹配掉「猫咪」、「事件」先匹配掉「救助事件」
        List<String> all = new ArrayList<>(nounOfWord.keySet());
        all.sort((a, b) -> b.length() - a.length());
        List<String> quoted = new ArrayList<>();
        for (String w : all) quoted.add(Pattern.quote(w));
        this.dataNounPattern = Pattern.compile(String.join("|", quoted));

        roleHints.addAll(strs(o, "roleHints"));
        roleStop.addAll(strs(o, "roleStop"));
        roleSuffixes.addAll(strs(o, "roleSuffixes"));
        externalFiles.addAll(strs(o, "externalFiles"));
        ignoreExts.addAll(strs(o, "ignoreExts"));
    }

    private static RuleVocab load() {
        List<String> errors = new ArrayList<>();
        try (InputStream in = RuleVocab.class.getResourceAsStream("/rules/vocab.json")) {
            if (in == null) {
                errors.add("classpath 里没有 /rules/vocab.json，词表为空");
                return new RuleVocab(new JsonObject(), errors);
            }
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            JsonObject o = JsonParser.parseString(text).getAsJsonObject();
            return new RuleVocab(o, errors);
        } catch (Exception e) {
            errors.add("读取 rules/vocab.json 失败：" + e.getMessage());
            return new RuleVocab(new JsonObject(), errors);
        }
    }

    private static JsonObject obj(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
    }

    private static List<String> strs(JsonObject o, String key) {
        List<String> out = new ArrayList<>();
        JsonElement e = o.get(key);
        if (e != null && e.isJsonArray()) {
            JsonArray a = e.getAsJsonArray();
            for (JsonElement x : a) out.add(x.getAsString());
        }
        return out;
    }
}
