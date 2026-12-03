package com.qqqlink.client.ui;

import com.qqqlink.QqqLink;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;

/** Translation helper: {@code Tr.t("button.sync")} is {@code qqq_link.button.sync}. */
public final class Tr {
    private Tr() {}

    public static MutableText t(String key, Object... args) {
        return Text.translatable(QqqLink.MOD_ID + "." + key, args);
    }
}
