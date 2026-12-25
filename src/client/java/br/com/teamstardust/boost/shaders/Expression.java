package br.com.teamstardust.boost.shaders;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Expressões de {@code uniform.*} e {@code variable.*} do shaders.properties. Todo valor é um vetor de floats (bool: 0 ou 1);
 * matrizes têm 16, por coluna.
 */
public final class Expression {
	public interface Node {
		/** @param variables valor de um nome já conhecido, ou nulo */
		float[] eval(Function<String, float[]> variables);
	}

	private static final Pattern TOKEN = Pattern.compile(
		"\\s*(?:((?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][+-]?\\d+)?)f?|([A-Za-z_]\\w*(?:\\.\\w+)*)|(&&|\\|\\||[<>=!]=|[-+*/%<>!(),])|(\\S))");

	private final List<String> tokens = new ArrayList<>();
	private int next;

	private Expression(String source) {
		Matcher m = TOKEN.matcher(source);
		while (m.find()) {
			if (m.group(4) != null) throw new IllegalArgumentException("símbolo inesperado em: " + source);
			tokens.add(m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : m.group(3));
		}
	}

	public static Node parse(String source) {
		Expression e = new Expression(source);
		Node node = e.binary(0);
		if (e.next != e.tokens.size()) throw new IllegalArgumentException("sobra na expressão: " + source);
		return node;
	}

	private static final String[][] LEVELS = {{"||"}, {"&&"}, {"==", "!="}, {"<", "<=", ">", ">="}, {"+", "-"}, {"*", "/", "%"}};

	private String peek() {
		return next < tokens.size() ? tokens.get(next) : "";
	}

	private void expect(String token) {
		if (!peek().equals(token)) throw new IllegalArgumentException("esperava " + token + " na expressão");
		next++;
	}

	private Node binary(int level) {
		if (level == LEVELS.length) return unary();
		Node left = binary(level + 1);
		while (List.of(LEVELS[level]).contains(peek())) {
			String op = tokens.get(next++);
			Node a = left, b = binary(level + 1);
			left = v -> apply(op, a.eval(v), b.eval(v));
		}
		return left;
	}

	private static float[] apply(String op, float[] a, float[] b) {
		float[] out = new float[Math.max(a.length, b.length)];
		for (int i = 0; i < out.length; i++) {
			float x = a[a.length == 1 ? 0 : i], y = b[b.length == 1 ? 0 : i];
			out[i] = switch (op) {
				case "||" -> bool(x != 0 || y != 0);
				case "&&" -> bool(x != 0 && y != 0);
				case "==" -> bool(x == y);
				case "!=" -> bool(x != y);
				case "<" -> bool(x < y);
				case "<=" -> bool(x <= y);
				case ">" -> bool(x > y);
				case ">=" -> bool(x >= y);
				case "+" -> x + y;
				case "-" -> x - y;
				case "*" -> x * y;
				case "/" -> x / y;
				default -> x % y;
			};
		}
		return out;
	}

	private static float bool(boolean b) {
		return b ? 1 : 0;
	}

	private Node unary() {
		String token = peek();
		if (token.isEmpty()) throw new IllegalArgumentException("expressão incompleta");
		next++;
		if (token.equals("-")) {
			Node inner = unary();
			return v -> map(inner.eval(v), x -> -x);
		}
		if (token.equals("!")) {
			Node inner = unary();
			return v -> map(inner.eval(v), x -> bool(x == 0));
		}
		if (token.equals("(")) {
			Node inner = binary(0);
			expect(")");
			return inner;
		}
		if (Character.isDigit(token.charAt(0)) || token.charAt(0) == '.') {
			float[] value = {Float.parseFloat(token)};
			return v -> value;
		}
		if (!peek().equals("(")) return name(token);
		next++;
		List<Node> args = new ArrayList<>();
		while (!peek().equals(")")) {
			args.add(binary(0));
			if (!peek().equals(")")) expect(",");
		}
		next++;
		return call(token, args);
	}

	private interface FloatOp {
		float apply(float x);
	}

	private static float[] map(float[] a, FloatOp op) {
		float[] out = new float[a.length];
		for (int i = 0; i < a.length; i++) out[i] = op.apply(a[i]);
		return out;
	}

	private static Node name(String name) {
		switch (name) {
			case "true" -> {
				return v -> new float[] {1};
			}
			case "false" -> {
				return v -> new float[] {0};
			}
			case "pi" -> {
				return v -> new float[] {(float) Math.PI};
			}
			default -> {}
		}
		String[] parts = name.split("\\.");
		return v -> {
			float[] value = v.apply(parts[0]);
			if (value == null) throw new IllegalStateException("nome desconhecido: " + parts[0]);
			if (parts.length == 1) return value;
			int index = component(parts[1]);
			if (parts.length == 3) index = index * 4 + component(parts[2]); // coluna.linha
			return new float[] {value[index]};
		};
	}

	private static int component(String c) {
		int i = "xyzw".indexOf(c);
		if (i < 0) i = "rgba".indexOf(c);
		return i >= 0 && c.length() == 1 ? i : Integer.parseInt(c);
	}

	private static Node call(String function, List<Node> args) {
		int n = args.size();
		if (function.equals("if")) {
			if (n < 3 || n % 2 == 0) throw new IllegalArgumentException("if precisa de condições, valores e um senão");
			return v -> {
				for (int i = 0; i + 1 < n; i += 2) if (args.get(i).eval(v)[0] != 0) return args.get(i + 1).eval(v);
				return args.get(n - 1).eval(v);
			};
		}
		if (function.matches("vec[234]")) {
			return v -> {
				float[] out = new float[function.charAt(3) - '0'];
				int at = 0;
				for (Node arg : args) for (float x : arg.eval(v)) if (at < out.length) out[at++] = x;
				while (at > 0 && at < out.length) out[at++] = out[0];
				return out;
			};
		}
		if (function.equals("smooth")) return smooth(args);
		if (function.equals("in")) {
			return v -> {
				float x = args.getFirst().eval(v)[0];
				return new float[] {bool(args.stream().skip(1).anyMatch(a -> a.eval(v)[0] == x))};
			};
		}
		UnaryOperator<float[]> op = switch (function) {
			case "sin" -> a -> new float[] {(float) Math.sin(a[0])};
			case "cos" -> a -> new float[] {(float) Math.cos(a[0])};
			case "tan" -> a -> new float[] {(float) Math.tan(a[0])};
			case "asin" -> a -> new float[] {(float) Math.asin(a[0])};
			case "acos" -> a -> new float[] {(float) Math.acos(a[0])};
			case "atan", "atan2" -> a -> new float[] {(float) (a.length == 1 ? Math.atan(a[0]) : Math.atan2(a[0], a[1]))};
			case "exp" -> a -> new float[] {(float) Math.exp(a[0])};
			case "log" -> a -> new float[] {(float) (a.length == 1 ? Math.log(a[0]) : Math.log(a[1]) / Math.log(a[0]))};
			case "sqrt" -> a -> new float[] {(float) Math.sqrt(a[0])};
			case "pow" -> a -> new float[] {(float) Math.pow(a[0], a[1])};
			case "abs" -> a -> new float[] {Math.abs(a[0])};
			case "floor" -> a -> new float[] {(float) Math.floor(a[0])};
			case "ceil" -> a -> new float[] {(float) Math.ceil(a[0])};
			case "round" -> a -> new float[] {Math.round(a[0])};
			case "frac" -> a -> new float[] {a[0] - (float) Math.floor(a[0])};
			case "signum", "sign" -> a -> new float[] {Math.signum(a[0])};
			case "torad" -> a -> new float[] {(float) Math.toRadians(a[0])};
			case "todeg" -> a -> new float[] {(float) Math.toDegrees(a[0])};
			case "fmod" -> a -> new float[] {a[0] - a[1] * (float) Math.floor(a[0] / a[1])};
			case "min" -> a -> {
				float out = a[0];
				for (float x : a) out = Math.min(out, x);
				return new float[] {out};
			};
			case "max" -> a -> {
				float out = a[0];
				for (float x : a) out = Math.max(out, x);
				return new float[] {out};
			};
			case "clamp" -> a -> new float[] {Math.max(a[1], Math.min(a[2], a[0]))};
			case "mix" -> a -> new float[] {a[0] + (a[1] - a[0]) * a[2]};
			case "step" -> a -> new float[] {bool(a[1] >= a[0])};
			case "between" -> a -> new float[] {bool(a[0] >= a[1] && a[0] <= a[2])};
			case "equals" -> a -> new float[] {bool(Math.abs(a[0] - a[1]) <= a[2])};
			default -> throw new IllegalArgumentException("função desconhecida: " + function);
		};
		return v -> {
			// os argumentos destas são escalares
			float[] values = new float[n];
			for (int i = 0; i < n; i++) values[i] = args.get(i).eval(v)[0];
			return op.apply(values);
		};
	}

	/** {@code smooth([id,] alvo, [subida, descida])}: o valor anda até o alvo; os tempos são meias-vidas em segundos. */
	private static Node smooth(List<Node> args) {
		int first = args.size() == 2 || args.size() == 4 ? 1 : 0;
		float[] state = {Float.NaN};
		return v -> {
			float target = args.get(first).eval(v)[0];
			float half = 1;
			if (args.size() >= first + 3) half = args.get(first + (target > state[0] ? 1 : 2)).eval(v)[0];
			float[] dt = v.apply("frameTime");
			if (Float.isNaN(state[0]) || half <= 0 || dt == null) state[0] = target;
			else state[0] += (target - state[0]) * (1 - (float) Math.pow(0.5, dt[0] / half));
			return new float[] {state[0]};
		};
	}
}
