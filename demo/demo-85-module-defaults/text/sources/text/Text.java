package text;

import org.apache.commons.lang3.StringUtils;

public class Text {

    public static String greet(String name) {
        return "Hello, " + StringUtils.capitalize(name) + "!";
    }
}
