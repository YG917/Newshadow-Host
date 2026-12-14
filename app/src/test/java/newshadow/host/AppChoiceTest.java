package newshadow.host;

import org.junit.Test;

import static org.junit.Assert.*;

public class AppChoiceTest {
    @Test public void nameAndPackageAreBothSearchable() {
        AppChoice item = new AppChoice("  示例笔记 ", "dev.example.Notes");
        assertTrue(item.matches("示例"));
        assertTrue(item.matches(" EXAMPLE.notes "));
        assertTrue(item.matches("  "));
        assertFalse(item.matches("日历"));
        assertEquals("示例笔记\ndev.example.Notes", item.toString());
    }

    @Test public void missingLabelDoesNotHideOrDuplicatePackageName() {
        assertEquals("dev.example", new AppChoice(null, "dev.example").toString());
        assertEquals("dev.example", new AppChoice(" ", "dev.example").toString());
    }
}
