package com.qqqlink;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Project-wide constants. */
public final class QqqLink {
    public static final String MOD_ID = "qqq_link";
    public static final Logger LOG = LogManager.getLogger("QQQ-LINK");

    /**
     * The one and only source of the official QQQ Craft modpack. Downloaded directly; no GitHub API,
     * no release discovery, no alternative URLs.
     */
    public static final String PACK_URL = "https://github.com/mrbear22/qqq-craft/releases/download/packs/modded-smp.mrpack";

    /** Installation attempts for the same pack archive before the player may continue without it. */
    public static final int MAX_ATTEMPTS_BEFORE_ESCAPE = 2;

    private QqqLink() {}
}
