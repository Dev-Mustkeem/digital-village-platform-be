package com.digitalvillage.kpi.application;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonAnySetter;

/**
 * @param name display name
 * @param valueType type of a reading value
 * @param unit unit symbol, or 1 for dimensionless numeric values
 * @param required whether the value is required in a reading
 * @param sensitivity data classification for future access policies
 * @param validation constraints applicable to the selected value type
 * @param aggregation declared reporting semantics for this immutable version
 */
public record KpiSchema(String name, ValueType valueType, String unit, Boolean required, Sensitivity sensitivity,
		Validation validation, Aggregation aggregation) {
	private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");
	private static final BigDecimal MIN_INTEGER = BigDecimal.valueOf(Long.MIN_VALUE);
	private static final BigDecimal MAX_INTEGER = BigDecimal.valueOf(Long.MAX_VALUE);

	/** @param code submitted KPI definition or ratio reference code
	 * @return normalized code or null for invalid input
	 */
	public static String normalizeCode(String code) {
		if (code == null) {
			return null;
		}
		String normalized = code.strip().toUpperCase(Locale.ROOT);
		return CODE.matcher(normalized).matches() ? normalized : null;
	}

	/** @param definitionCode normalized code of this definition
	 * @return normalized immutable schema or null for unsupported settings
	 */
	public KpiSchema normalized(String definitionCode) {
		String label = clean(name, 160);
		String symbol = clean(unit, 32);
		if (label == null || valueType == null || required == null || sensitivity == null || aggregation == null
				|| (valueType.numeric() ? symbol == null : unit != null)) {
			return null;
		}
		Validation rules = validation == null ? new Validation(null, null, null, null) : validation;
		Aggregation settings = aggregation.normalized(valueType, definitionCode);
		return settings == null || !rules.validFor(valueType) ? null
				: new KpiSchema(label, valueType, symbol, required, sensitivity, rules, settings);
	}

	/** @param value normalized non-null JSON scalar
	 * @return whether this reading value matches the type and constraints
	 */
	public boolean acceptsValue(Object value) {
		return switch (valueType) {
			case INTEGER, DECIMAL -> value instanceof BigDecimal decimal && Validation.validNumber(decimal, valueType)
					&& (validation.minimum() == null || decimal.compareTo(validation.minimum()) >= 0)
					&& (validation.maximum() == null || decimal.compareTo(validation.maximum()) <= 0);
			case BOOLEAN -> value instanceof Boolean;
			case TEXT -> value instanceof String text && acceptsLength(text.codePointCount(0, text.length()));
		};
	}

	/** @param length observed number of text code points
	 * @return whether text fits the schema and the platform bound
	 */
	private boolean acceptsLength(int length) {
		return length <= 4096 && (validation.minLength() == null || length >= validation.minLength())
				&& (validation.maxLength() == null || length <= validation.maxLength());
	}

	/** @param field unrecognized schema setting
	 * @param value ignored submitted value
	 * @throws IllegalArgumentException when an unrecognized setting is submitted
	 */
	@JsonAnySetter
	public void rejectUnknownField(String field, Object value) {
		throw new IllegalArgumentException("Unknown KPI schema field: " + field);
	}

	/** @param value submitted text
	 * @param limit maximum number of Unicode code points
	 * @return trimmed usable text or null */
	private static String clean(String value, int limit) {
		if (value == null) {
			return null;
		}
		String trimmed = value.strip();
		return trimmed.isEmpty() || trimmed.codePointCount(0, trimmed.length()) > limit
				|| trimmed.codePoints().anyMatch(Character::isISOControl) ? null : trimmed;
	}

	/** Value types supported by the initial KPI schema. */
	public enum ValueType {
		INTEGER, DECIMAL, BOOLEAN, TEXT;

		/** @return whether the type admits numeric values and units */
		public boolean numeric() {
			return this == INTEGER || this == DECIMAL;
		}
	}

	/** Classifications stored with a KPI version. */
	public enum Sensitivity { PUBLIC, INTERNAL, RESTRICTED }

	/** Supported aggregation operations. */
	public enum Method { SUM, AVG, MIN, MAX, COUNT, DISTINCT_COUNT, RATIO, NONE }

	/** Weighting of aggregate inputs. */
	public enum Weighting { NONE, SAMPLE_COUNT }

	/** Treatment of null observations in an aggregate. */
	public enum NullHandling { SKIP, ZERO }

	/** @param minimum inclusive numeric lower bound
	 * @param maximum inclusive numeric upper bound
	 * @param minLength inclusive minimum text length in Unicode code points
	 * @param maxLength inclusive maximum text length in Unicode code points
	 */
	public record Validation(BigDecimal minimum, BigDecimal maximum, Integer minLength, Integer maxLength) {
		/** @param field unrecognized validation setting
		 * @param value ignored submitted value
		 * @throws IllegalArgumentException when an unrecognized rule is submitted
		 */
		@JsonAnySetter
		public void rejectUnknownField(String field, Object value) {
			throw new IllegalArgumentException("Unknown KPI validation rule: " + field);
		}

		/** @param type KPI value type
		 * @return whether the rules are compatible and bounds are ordered */
		private boolean validFor(ValueType type) {
			if (type.numeric()) {
				return minLength == null && maxLength == null && validNumber(minimum, type) && validNumber(maximum, type)
						&& (minimum == null || maximum == null || minimum.compareTo(maximum) <= 0);
			}
			return minimum == null && maximum == null && (type == ValueType.TEXT
					? validLength(minLength) && validLength(maxLength)
							&& (minLength == null || maxLength == null || minLength <= maxLength)
					: minLength == null && maxLength == null);
		}

		/** @param value optional bound
		 * @param type numeric KPI value type
		 * @return whether the bound fits the supported range and precision */
		private static boolean validNumber(BigDecimal value, ValueType type) {
			if (value == null) {
				return true;
			}
			if (value.precision() > 38 || value.scale() < -38 || value.scale() > 18
					|| (long) value.precision() - value.scale() > 38) {
				return false;
			}
			return type == ValueType.DECIMAL || (value.stripTrailingZeros().scale() <= 0
					&& value.compareTo(MIN_INTEGER) >= 0 && value.compareTo(MAX_INTEGER) <= 0);
		}

		/** @param length optional text length bound
		 * @return whether the bound fits the text validation range */
		private static boolean validLength(Integer length) {
			return length == null || (length >= 0 && length <= 4096);
		}
	}

	/** @param method aggregation operation
	 * @param weighting weighting policy
	 * @param nullHandling null handling policy
	 * @param numeratorCode optional same-service numerator KPI
	 * @param denominatorCode optional same-service denominator KPI
	 */
	public record Aggregation(Method method, Weighting weighting, NullHandling nullHandling, String numeratorCode,
			String denominatorCode) {
		/** @param field unrecognized aggregation setting
		 * @param value ignored submitted value
		 * @throws IllegalArgumentException when an unrecognized setting is submitted
		 */
		@JsonAnySetter
		public void rejectUnknownField(String field, Object value) {
			throw new IllegalArgumentException("Unknown KPI aggregation setting: " + field);
		}

		/** @param type KPI value type
		 * @param definitionCode code of the enclosing KPI definition
		 * @return normalized settings or null if incompatible */
		private Aggregation normalized(ValueType type, String definitionCode) {
			if (method == null || weighting == null || nullHandling == null
					|| weighting != (method == Method.AVG ? Weighting.SAMPLE_COUNT : Weighting.NONE)) {
				return null;
			}
			boolean numericMethod = switch (method) {
				case SUM, AVG, MIN, MAX -> true;
				default -> false;
			};
			if ((numericMethod && !type.numeric()) || (nullHandling == NullHandling.ZERO && !numericMethod)) {
				return null;
			}
			if (method != Method.RATIO) {
				return numeratorCode == null && denominatorCode == null ? this : null;
			}
			String numerator = normalizeCode(numeratorCode);
			String denominator = normalizeCode(denominatorCode);
			if (type != ValueType.DECIMAL || numerator == null || denominator == null || numerator.equals(denominator)
					|| numerator.equals(definitionCode) || denominator.equals(definitionCode)) {
				return null;
			}
			return new Aggregation(method, weighting, nullHandling, numerator, denominator);
		}
	}
}
