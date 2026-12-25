package com.winlator;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Text edits on Wine's user.reg / system.reg hives, implemented in pure Java so they can be
 * applied on device while wineserver is stopped (wineserver rewrites both hives on exit).
 *
 * Mirrors the verified Razer Edge combo (docs/razer-edge-working-combo.md):
 *  - HKCU\Software\Wine\DllOverrides = native,builtin for the Microsoft redistributable names
 *  - HKCU\Software\Nexon Launcher\Prerequisites\directx and HKCU\Software\Nexon\NGS\NGService\0
 *  - HKLM Installer\Products for the VC++ 2010 x86/x64 product ids in both registry views
 *  - HKLM System\ControlSet001\Control\Session Manager\Environment: FEX_SMCCHECKS + HODLL
 *  - font registry cleanup (host paths dropped; basenames in C:\windows\Fonts kept/normalised)
 *  - merge the bundled fonts.reg entries for fonts that are actually present in C:\windows\Fonts
 */
public final class MabinogiReg {
    public static final String[] MABI_DLL_OVERRIDES = {
        "d3d8", "d3d9", "d3d10core", "d3d11", "dxgi",
        "d3dx9_43", "d3dx10_43", "d3dx11_43", "d3dcsx_43", "d3dcompiler_43",
        "xaudio2_7", "xactengine3_7", "xapofx1_5", "xinput1_3",
        "msvcr100", "msvcp100", "vcomp100", "mfc100", "mfc100u", "mfcm100", "mfcm100u", "atl100",
        "msvcp140", "vcruntime140", "vcruntime140_1", "concrt140", "vccorlib140",
        "msvcp80", "msvcr80", "msvcp90", "msvcr90"
    };

    public static final String[] PREREQ_USER_KEYS = {
        "Software\\Nexon Launcher\\Prerequisites\\directx",
        "Software\\Nexon\\NGS\\NGService\\0"
    };

    public static final String[][] INSTALLER_PRODUCTS = {
        {"1926E8D15D0BCE53481466615F760A7F", "Microsoft Visual C++ 2010  x86 Redistributable"},
        {"1D5E3C0FEDA1E123187686FED06E995A", "Microsoft Visual C++ 2010   x64 Redistributable"}
    };

    private static final String ENV_KEY = "System\\ControlSet001\\Control\\Session Manager\\Environment";
    private static final String[][] ENV_VALUES = {
        {"FEX_SMCCHECKS", "\"none\""},
        {"HODLL", "\"libwow64fex.dll\""}
    };

    private static final String[] USER_FONT_SECTIONS = {
        "Software\\Wine\\Fonts\\External Fonts"
    };

    private static final String[] SYSTEM_FONT_SECTIONS = {
        "Software\\Microsoft\\Windows\\CurrentVersion\\Fonts",
        "Software\\Microsoft\\Windows NT\\CurrentVersion\\Fonts",
        "Software\\Wow6432Node\\Microsoft\\Windows NT\\CurrentVersion\\Fonts"
    };

    private static final String[] SYSTEM_FONT_MERGE_SECTIONS = {
        "Software\\Microsoft\\Windows NT\\CurrentVersion\\Fonts",
        "Software\\Microsoft\\Windows\\CurrentVersion\\Fonts"
    };

    private static final String[] INSTALLER_VIEWS = {
        "Software\\Classes\\Installer\\Products",
        "Software\\Wow6432Node\\Classes\\Installer\\Products"
    };

    public static final class Result {
        public boolean changed;
        public final List<String> notes = new ArrayList<>();
    }

    private MabinogiReg() {}

    public static Result patchUser(List<String> lines, Set<String> allowedLower, Map<String, String> fontEntries) {
        Result r = new Result();
        for (String n : MABI_DLL_OVERRIDES) setValue(lines, "Software\\Wine\\DllOverrides", n, "\"native,builtin\"", r);
        for (String k : PREREQ_USER_KEYS) if (ensureKey(lines, k)) r.changed = true;
        if (cleanFontSections(lines, USER_FONT_SECTIONS, allowedLower)) r.changed = true;
        return r;
    }

    public static Result patchSystem(List<String> lines, Set<String> allowedLower, Map<String, String> fontEntries) {
        Result r = new Result();
        for (String[] kv : ENV_VALUES) setValue(lines, ENV_KEY, kv[0], kv[1], r);
        for (String[] prod : INSTALLER_PRODUCTS) {
            for (String view : INSTALLER_VIEWS) {
                setValue(lines, view + "\\" + prod[0], "ProductName", "str(7):\"" + prod[1] + "\\0\"", r);
            }
        }
        if (cleanFontSections(lines, SYSTEM_FONT_SECTIONS, allowedLower)) r.changed = true;
        if (fontEntries != null && !fontEntries.isEmpty()) {
            for (String key : SYSTEM_FONT_MERGE_SECTIONS) {
                if (mergeFontSection(lines, key, fontEntries)) r.changed = true;
            }
        }
        return r;
    }

    // ---- hive text helpers ----

    /** The logical key name inside a [key] header line, or null for non-header lines. */
    private static String headerName(String line) {
        if (!line.startsWith("[")) return null;
        int e = line.lastIndexOf(']');
        if (e <= 0) return null;
        return line.substring(1, e).replace("\\\\", "\\");
    }

    private static String escapeKey(String key) {
        return "[" + key.replace("\\", "\\\\") + "]";
    }

    private static int findSection(List<String> lines, String key) {
        for (int i = 0; i < lines.size(); i++) {
            String n = headerName(lines.get(i));
            if (n != null && n.equalsIgnoreCase(key)) return i;
        }
        return -1;
    }

    private static int sectionEnd(List<String> lines, int headerIdx) {
        for (int i = headerIdx + 1; i < lines.size(); i++) {
            if (lines.get(i).startsWith("[")) return i;
        }
        return lines.size();
    }

    private static int appendSection(List<String> lines, String key) {
        if (!lines.isEmpty() && !lines.get(lines.size() - 1).isEmpty()) lines.add("");
        lines.add(escapeKey(key) + " " + (System.currentTimeMillis() / 1000));
        return lines.size() - 1;
    }

    private static int ensureSection(List<String> lines, String key) {
        int idx = findSection(lines, key);
        if (idx >= 0) return idx;
        String[] parts = key.split("\\\\");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append('\\');
            sb.append(parts[i]);
            String prefix = sb.toString();
            if (findSection(lines, prefix) < 0) appendSection(lines, prefix);
        }
        return findSection(lines, key);
    }

    private static boolean ensureKey(List<String> lines, String key) {
        if (findSection(lines, key) >= 0) return false;
        ensureSection(lines, key);
        return true;
    }

    private static void setValue(List<String> lines, String key, String name, String rhs, Result r) {
        int s = ensureSection(lines, key);
        int e = sectionEnd(lines, s);
        String needle = ("\"" + name + "\"=").toLowerCase(Locale.US);
        String line = "\"" + name + "\"=" + rhs;
        int found = -1;
        for (int i = s + 1; i < e; i++) {
            String t = lines.get(i).trim();
            if (t.toLowerCase(Locale.US).startsWith(needle)) { found = i; break; }
        }
        if (found >= 0) {
            if (!lines.get(found).equals(line)) { lines.set(found, line); r.changed = true; }
        } else {
            int ins = s + 1;
            while (ins < lines.size() && lines.get(ins).startsWith("#")) ins++;
            lines.add(ins, line);
            r.changed = true;
        }
    }

    // ---- fonts ----

    private static String baseName(String path) {
        String p = path.replace("/", "\\");
        int i = p.lastIndexOf('\\');
        return i >= 0 ? p.substring(i + 1) : p;
    }

    private static boolean cleanFontSections(List<String> lines, String[] sections, Set<String> allowedLower) {
        Set<String> targets = new HashSet<>();
        for (String s : sections) targets.add(s.toLowerCase(Locale.US));
        boolean changed = false;
        String cur = null;
        for (int i = 0; i < lines.size(); ) {
            String line = lines.get(i);
            String hn = headerName(line);
            if (hn != null) { cur = hn; i++; continue; }
            if (cur != null && targets.contains(cur.toLowerCase(Locale.US)) && line.contains("=")) {
                int eq = line.indexOf('=');
                String rhs = line.substring(eq + 1).trim();
                if (rhs.length() >= 2 && rhs.startsWith("\"") && rhs.endsWith("\"")) {
                    String raw = rhs.substring(1, rhs.length() - 1).replace("\\\\", "\\");
                    String base = baseName(raw);
                    if (allowedLower.contains(base.toLowerCase(Locale.US))) {
                        String wanted = line.substring(0, eq) + "=\"" + base + "\"";
                        if (!wanted.equals(line)) { lines.set(i, wanted); changed = true; }
                    } else {
                        lines.remove(i);
                        changed = true;
                        continue;
                    }
                }
            }
            i++;
        }
        return changed;
    }

    private static boolean mergeFontSection(List<String> lines, String key, Map<String, String> fontEntries) {
        boolean changed = false;
        int s = ensureSection(lines, key);
        int e = sectionEnd(lines, s);
        if (e == lines.size() && e > 0 && lines.get(e - 1).isEmpty()) e--;
        Set<String> have = new HashSet<>();
        for (int i = s + 1; i < e; i++) {
            String t = lines.get(i).trim();
            int eq = t.indexOf('=');
            if (t.startsWith("\"") && eq > 0) have.add(t.substring(0, eq).toLowerCase(Locale.US));
        }
        for (Map.Entry<String, String> en : fontEntries.entrySet()) {
            String lhs = en.getKey();
            if (have.contains(lhs.toLowerCase(Locale.US))) continue;
            lines.add(e, lhs + "=\"" + en.getValue() + "\"");
            e++;
            have.add(lhs.toLowerCase(Locale.US));
            changed = true;
        }
        return changed;
    }
}
