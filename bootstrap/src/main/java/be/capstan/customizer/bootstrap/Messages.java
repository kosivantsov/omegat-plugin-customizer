package be.capstan.customizer.bootstrap;

import java.text.MessageFormat;
import java.util.Locale;
import java.util.MissingResourceException;
import java.util.ResourceBundle;

public final class Messages {

    private static final String BUNDLE_NAME = "be.capstan.customizer.bootstrap.Messages";
    private static final ResourceBundle BUNDLE = ResourceBundle.getBundle(BUNDLE_NAME, Locale.getDefault());

    private Messages() {
    }

    public static String get(String key) {
        try {
            return BUNDLE.getString(key);
        } catch (MissingResourceException ex) {
            return "!" + key + "!";
        }
    }

    public static String format(String key, Object... args) {
        return MessageFormat.format(get(key), args);
    }
}
