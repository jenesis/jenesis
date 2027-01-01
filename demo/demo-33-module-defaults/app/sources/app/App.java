package app;

import java.io.DataInputStream;
import java.io.IOException;

import legacy.Legacy;
import org.apache.commons.lang3.StringUtils;
import text.Text;

public class App {

    public static void main(String[] args) throws IOException {
        System.out.println(Text.greet("modules"));
        System.out.println("app compiles for " + release(App.class));
        System.out.println("legacy compiles for " + release(Legacy.class));
        System.out.println("commons-lang3 is " + StringUtils.class.getModule().getDescriptor().rawVersion().orElse("unknown"));
    }

    private static int release(Class<?> type) throws IOException {
        try (DataInputStream in = new DataInputStream(type.getResourceAsStream(type.getSimpleName() + ".class"))) {
            in.readInt();
            in.readUnsignedShort();
            return in.readUnsignedShort() - 44;
        }
    }
}
