package com.dravorax.essentialsdx.moderation;

public enum PunishmentType {
    KICK,
    WARN,
    MUTE,
    TEMP_MUTE,
    BAN,
    TEMP_BAN,
    BLACKLIST,
    FREEZE,
    JAIL;

    public boolean banLike() {
        return this == BAN || this == TEMP_BAN || this == BLACKLIST;
    }

    public boolean muteLike() {
        return this == MUTE || this == TEMP_MUTE;
    }
}
