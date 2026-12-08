package dev.easyeconomy.util;

// Turns a raw item id into a readable name: minecraft:netherite_ingot
// becomes Netherite Ingot. Pure java so the core tests can check it. Used
// wherever a menu or message would otherwise show the raw id.
public final class ItemNames {
	private ItemNames() {
	}

	public static String pretty(String id) {
		if (id == null || id.isBlank()) {
			return "";
		}
		String path = id.indexOf(':') >= 0 ? id.substring(id.indexOf(':') + 1) : id;
		path = path.substring(path.lastIndexOf('/') + 1);
		StringBuilder out = new StringBuilder();
		for (String word : path.split("_+")) {
			if (word.isEmpty()) {
				continue;
			}
			if (out.length() > 0) {
				out.append(' ');
			}
			boolean small = out.length() > 0 && (word.equals("of") || word.equals("and") || word.equals("the") || word.equals("on") || word.equals("a"));
			out.append(small ? word : Character.toUpperCase(word.charAt(0)) + word.substring(1));
		}
		return out.toString();
	}

	// True when a translated name is really a raw key or id, so the caller
	// should use pretty() instead.
	public static boolean looksRaw(String name, String id) {
		if (name == null || name.isBlank()) {
			return true;
		}
		return name.contains("_") || name.startsWith("item.") || name.startsWith("block.") || (id != null && name.equals(id));
	}
}
