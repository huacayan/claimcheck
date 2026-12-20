package com.claimcheck.common;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

public final class JsonUtil {
    public static final Gson GSON = new GsonBuilder().serializeNulls().disableHtmlEscaping().create();

    private JsonUtil() {}
}
