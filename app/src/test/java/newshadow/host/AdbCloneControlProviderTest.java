package newshadow.host;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public final class AdbCloneControlProviderTest {
    @Test public void acceptsOnlyCanonicalNonnegativeVirtualUser() {
        assertEquals(0, AdbCloneControlProvider.parseVirtualUser(0));
        assertEquals(7, AdbCloneControlProvider.parseVirtualUser("7"));
        assertEquals(7, AdbCloneControlProvider.parseVirtualUser(7L));
        assertThrows(IllegalArgumentException.class,
                () -> AdbCloneControlProvider.parseVirtualUser(-1));
        assertThrows(IllegalArgumentException.class,
                () -> AdbCloneControlProvider.parseVirtualUser("01"));
        assertThrows(IllegalArgumentException.class,
                () -> AdbCloneControlProvider.parseVirtualUser("+1"));
        assertThrows(IllegalArgumentException.class,
                () -> AdbCloneControlProvider.parseVirtualUser("2147483648"));
        assertThrows(IllegalArgumentException.class,
                () -> AdbCloneControlProvider.parseVirtualUser(-1L));
        assertThrows(IllegalArgumentException.class,
                () -> AdbCloneControlProvider.parseVirtualUser(2147483648L));
        assertThrows(IllegalArgumentException.class,
                () -> AdbCloneControlProvider.parseVirtualUser(null));
        assertThrows(IllegalArgumentException.class,
                () -> AdbCloneControlProvider.parseVirtualUser(0.0));
        assertThrows(IllegalArgumentException.class,
                () -> AdbCloneControlProvider.parseVirtualUser(true));
        assertThrows(IllegalArgumentException.class,
                () -> AdbCloneControlProvider.parseVirtualUser("0 "));
    }
}
