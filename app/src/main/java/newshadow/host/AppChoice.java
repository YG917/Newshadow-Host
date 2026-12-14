package newshadow.host;

import java.util.Locale;

/** The picker never confuses two apps with the same display name. */
final class AppChoice {
    final String label;
    final String packageName;
    private final String searchable;

    AppChoice(String label, String packageName) {
        this.label = label == null || label.trim().isEmpty() ? packageName : label.trim();
        this.packageName = packageName;
        searchable = (this.label + "\n" + packageName).toLowerCase(Locale.ROOT);
    }

    boolean matches(String query) {
        return searchable.contains(query.trim().toLowerCase(Locale.ROOT));
    }

    @Override public String toString() {
        return label.equals(packageName) ? packageName : label + "\n" + packageName;
    }
}
