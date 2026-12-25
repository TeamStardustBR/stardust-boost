package br.com.teamstardust.boost.pack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** {@code block.<id> = nome:propriedade=valor ...} do block.properties. */
public final class BlockIds {
	public record Rule(String block, Map<String, String> properties, int id) {}

	private final Map<String, List<Rule>> rules = new HashMap<>();

	/** @param entries chave {@code block.<id>} e a lista de blocos, já pré-processadas */
	public BlockIds(Map<String, String> entries) {
		entries.forEach((key, value) -> {
			int id = Integer.parseInt(key.substring(key.indexOf('.') + 1));
			for (String token : value.trim().split("\\s+")) {
				if (token.isEmpty()) continue;
				List<String> name = new ArrayList<>();
				Map<String, String> properties = new LinkedHashMap<>();
				for (String part : token.split(":")) {
					int equals = part.indexOf('=');
					if (equals < 0) name.add(part);
					else properties.put(part.substring(0, equals), part.substring(equals + 1));
				}
				if (name.isEmpty() || name.size() > 2) continue;
				String block = name.size() == 1 ? "minecraft:" + name.getFirst() : name.get(0) + ":" + name.get(1);
				rules.computeIfAbsent(block, k -> new ArrayList<>()).add(new Rule(block, properties, id));
			}
		});
	}

	/** @return o id da primeira regra cujas propriedades batem, ou -1 */
	public int id(String block, Map<String, String> state) {
		for (Rule rule : rules.getOrDefault(block, List.of())) {
			if (rule.properties().entrySet().stream().allMatch(p -> p.getValue().equals(state.get(p.getKey())))) return rule.id();
		}
		return -1;
	}
}
