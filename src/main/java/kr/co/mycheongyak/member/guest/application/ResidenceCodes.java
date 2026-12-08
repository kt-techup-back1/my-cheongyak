package kr.co.mycheongyak.member.guest.application;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Properties;

final class ResidenceCodes {
    private static final Properties CODES = load();

    private ResidenceCodes() { }

    static boolean contains(String code) {
        return CODES.containsKey(code);
    }

    static String housingArea(String city) {
        return CODES.getProperty(city);
    }

    private static Properties load() {
        var codes = new Properties();
        try (var input = ResidenceCodes.class.getResourceAsStream("/reference/residence-codes.properties")) {
            if (input == null) {
                throw new IllegalStateException("Missing residence codes");
            }
            codes.load(input);
            return codes;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
