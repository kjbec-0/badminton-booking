package com.zkw.badminton.common;

public final class RedisKeys {
    private RedisKeys() {}

    public static final String VENUE_CACHE_PREFIX = "cache:venue:";
    public static final String VENUE_LOCK_PREFIX  = "lock:venue:";
    public static final String VENUE_GEO_KEY      = "geo:venue";

    public static final String SLOT_STOCK_PREFIX  = "slot:stock:";
    public static final String SLOT_BOOKED_PREFIX = "slot:booked:";
    public static final String SLOT_META_PREFIX   = "slot:meta:";

    public static final String ORDER_LOCK_PREFIX  = "lock:order:user:";

    public static final String FEED_GLOBAL_KEY    = "feed:global";
    public static final String FEED_INBOX_PREFIX  = "feed:inbox:";

    public static final String AUTH_TOKEN_PREFIX  = "auth:token:";

    public static String authToken(String token) {
        return AUTH_TOKEN_PREFIX + token;
    }

    public static String venueCache(Long venueId) {
        return VENUE_CACHE_PREFIX + venueId;
    }

    public static String venueLock(Long venueId) {
        return VENUE_LOCK_PREFIX + venueId;
    }

    public static String slotStock(Long slotId) {
        return SLOT_STOCK_PREFIX + slotId;
    }

    public static String slotBooked(Long slotId) {
        return SLOT_BOOKED_PREFIX + slotId;
    }

    public static String orderLock(Long userId) {
        return ORDER_LOCK_PREFIX + userId;
    }

    public static String feedInbox(Long userId) {
        return FEED_INBOX_PREFIX + userId;
    }
}
