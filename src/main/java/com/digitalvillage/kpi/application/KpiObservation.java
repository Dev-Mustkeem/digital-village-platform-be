package com.digitalvillage.kpi.application;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

import com.digitalvillage.shared.security.Sha256;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

/** Parses one bounded KPI observation and produces a canonical retry fingerprint. */
@Component
public class KpiObservation {
	public static final int MAX_BODY_BYTES = 65_536;
	private static final int MAX_VALUES = 100;
	private static final Set<String> FIELDS = Set.of("schemaVersion", "idempotencyKey", "recordedAt", "assetCode", "values", "units");
	private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}");
	private static final Pattern ASSET_CODE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
	private static final Instant EARLIEST_SUPPORTED = Instant.parse("1970-01-01T00:00:00Z");
	private static final Instant LATEST_SUPPORTED = Instant.parse("9999-12-31T23:59:59.999999Z");
	private final ObjectMapper json;
	private final ObjectReader reader;

	/** @param json application JSON configuration */
	public KpiObservation(ObjectMapper json) {
		this.json = json;
		this.reader = json.reader()
				.with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
						DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
	}

	/** @param body already size-bounded received JSON
	 * @return normalized observation, or null when malformed
	 */
	public Input parse(byte[] body) {
		JsonNode root;
		try {
			root = reader.readTree(body);
		}
		catch (JacksonException malformed) {
			return null;
		}
		if (root == null || !root.isObject() || root.properties().stream().anyMatch(field -> !FIELDS.contains(field.getKey()))
				|| !root.path("schemaVersion").isIntegralNumber() || !root.path("schemaVersion").canConvertToInt()
				|| root.path("schemaVersion").intValue() != 1) {
			return null;
		}
		String key = text(root.path("idempotencyKey"));
		String asset = text(root.path("assetCode"));
		String timestamp = text(root.path("recordedAt"));
		if (key == null || !IDEMPOTENCY_KEY.matcher(key).matches() || asset == null || !ASSET_CODE.matcher(asset).matches()
				|| timestamp == null) {
			return null;
		}
		Instant recordedAt;
		try {
			recordedAt = Instant.parse(timestamp);
		}
		catch (DateTimeParseException malformed) {
			return null;
		}
		if (recordedAt.isBefore(EARLIEST_SUPPORTED) || recordedAt.isAfter(LATEST_SUPPORTED) || recordedAt.getNano() % 1000 != 0) {
			return null;
		}
		var values = values(root.path("values"));
		var units = units(root.path("units"));
		if (values == null || units == null || !values.keySet().containsAll(units.keySet())) {
			return null;
		}
		byte[] fingerprint = Sha256.digest(json.writeValueAsBytes(List.of(1, recordedAt.toString(), asset, values, units)));
		return new Input(key, recordedAt, asset, Map.copyOf(values), Map.copyOf(units), fingerprint);
	}

	/** @param input submitted scalar value map
	 * @return ordered normalized values or null for an invalid map
	 */
	private Map<String, Object> values(JsonNode input) {
		if (!input.isObject() || input.isEmpty() || input.size() > MAX_VALUES) {
			return null;
		}
		Map<String, Object> result = new TreeMap<>();
		for (var field : input.properties()) {
			String code = KpiSchema.normalizeCode(field.getKey());
			JsonNode value = field.getValue();
			Object scalar = value.isNumber() ? numeric(value) : value.isBoolean() ? value.booleanValue() : text(value);
			if (code == null || scalar == null || result.putIfAbsent(code, scalar) != null) {
				return null;
			}
		}
		return result;
	}

	/** @param input submitted optional unit assertions
	 * @return ordered normalized units or null for an invalid map
	 */
	private Map<String, String> units(JsonNode input) {
		Map<String, String> result = new TreeMap<>();
		if (input.isMissingNode()) {
			return result;
		}
		if (!input.isObject() || input.size() > MAX_VALUES) {
			return null;
		}
		for (var field : input.properties()) {
			String code = KpiSchema.normalizeCode(field.getKey());
			String unit = text(field.getValue());
			if (code == null || unit == null || unit.isBlank() || unit.codePointCount(0, unit.length()) > 32
					|| result.putIfAbsent(code, unit) != null) {
				return null;
			}
		}
		return result;
	}

	/** @param value JSON value to read
	 * @return textual value without NUL characters, or null
	 */
	private String text(JsonNode value) {
		if (!value.isTextual()) {
			return null;
		}
		String text = value.stringValue();
		return text.indexOf('\0') >= 0 || text.codePoints().anyMatch(point -> point >= 0xD800 && point <= 0xDFFF)
				? null : text;
	}

	/** @param value numeric JSON value
	 * @return canonical bounded decimal, or null for unsupported precision
	 */
	private Object numeric(JsonNode value) {
		var decimal = value.decimalValue();
		if (decimal.precision() > 38 || decimal.scale() < -38 || decimal.scale() > 18
				|| (long) decimal.precision() - decimal.scale() > 38) {
			return null;
		}
		return decimal.stripTrailingZeros();
	}

	/** @param idempotencyKey client key scoped by provider and service
	 * @param recordedAt observation time
	 * @param assetCode external code in the credential namespace
	 * @param values normalized supplied scalar values
	 * @param units optional asserted units by KPI code
	 * @param fingerprint canonical request fingerprint
	 */
	public record Input(String idempotencyKey, Instant recordedAt, String assetCode, Map<String, Object> values,
			Map<String, String> units, byte[] fingerprint) {}
}
