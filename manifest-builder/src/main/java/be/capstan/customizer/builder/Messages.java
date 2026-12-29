package be.capstan.customizer.builder;

import java.text.MessageFormat;
import java.util.ResourceBundle;

public final class Messages {

    private static final ResourceBundle BUNDLE =
            ResourceBundle.getBundle("be.capstan.customizer.builder.Messages");

    private Messages() {
    }

    public static String get(String key) {
        return BUNDLE.getString(key);
    }

    public static String format(String key, Object... args) {
        return MessageFormat.format(BUNDLE.getString(key), args);
    }
}