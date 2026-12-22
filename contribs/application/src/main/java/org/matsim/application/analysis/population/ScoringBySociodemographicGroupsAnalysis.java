package org.matsim.application.analysis.population;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.application.options.CsvOptions;
import org.matsim.core.utils.io.IOUtils;
import tech.tablesaw.api.*;
import tech.tablesaw.columns.Column;
import tech.tablesaw.io.csv.CsvReadOptions;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static tech.tablesaw.aggregate.AggregateFunctions.mean;

final class ScoringBySociodemographicGroupsAnalysis {

	private final static Logger log = LogManager.getLogger(ScoringBySociodemographicGroupsAnalysis.class);

	private final List<Group> groups;

	private static Map<String, Category> categories;

	ScoringBySociodemographicGroupsAnalysis(String groupBy) throws IOException {
		this.groups = new ArrayList<>();
		this.categories = new HashMap<>();

		// Create Categories from groupBy-string
		// for loop iterates the following:
		// [age=0-12,12-18,18+],[license=yes,no]
		 for(String attributes: groupBy.split(";")) {
			 //separate attribute from its values:
			 // [age],[0-12,12-18,18+]
			 String[] attributeValues = attributes.split("=");
			 // Why is this necessary? // DR2026-11-30
			 String attribute = attributeValues[0].trim().replace('-', '_');   // economic-status zu economic_status

			 Category category;
			 Table data;
			// Returns empty set when attribute is empty
			if( attributeValues.length == 1 ) {
				category = new Category(Set.of());
			}
			// Put attributeValues[1] in a set of categories
			else {

				category = new Category(new LinkedHashSet<>(
                Arrays.asList(attributeValues[1].split(","))));

			}
			categories.put(
				attribute, // age, income
				category
			);

			groups.add(new Group(List.of(attribute)));

		}

		log.info("Detected Groups {}:", categories.keySet());
		log.info("Ranges Detected {}:", categories.values());
	}

	// Label Persons into groups
	void groupPersons(Table persons) {
		for (Group g : groups) {
			for (String c : g.columns) {

				if (!persons.columnNames().contains(c)) {
					log.error("Column {} not found in persons table", c);
					persons.addColumns(StringColumn.create(c, persons.rowCount()));
					continue;
				}

				Column<?> column = persons.column(c);

				StringColumn copy = column.emptyCopy(column.size()).asStringColumn().setName(c);
				column.mapInto((Object value) -> categories.get(c).categorize(value), copy);
				persons.replaceColumn(c, copy);
			}
		}
	}

//	void writeScoreStats(Table filteredPersons, Function<String, Path> output){
//
//		 for(Group group : groups){
//			 String[] groupCols = group.columns.toArray(new String[0]);
//
//			 Table stats = filteredPersons.summarize("executed_score", mean)
//				 .by(groupCols); // Age, Income, Economic Status, Employment
//			 stats.column(stats.columnCount() - 1).setName("average_score");
//
//
//			 // Putting the Groups in Order
//			 Comparator<Row> cmp = null;
//			 for (String c: groupCols){
//				 Comparator<Row> next = Comparator.comparing((Row r) -> r.getString(c), BIN_ORDER);
//				 cmp = (cmp == null) ? next : cmp.thenComparing(next);
//			 }
//
//			 stats = stats.sortOn(cmp);
//
//			 String name = String.join("_", group.columns);
//			 stats.write().csv(output.apply(name).toFile());
//
//		 }
//
//	}

	void writeScoreStats(Table filteredPersons, Table trips, Function<String, Path> output) {

		String[] statNames = {"lower_fence", "q1", "median", "q3", "upper_fence"};



		Set<String> mobilePersons = trips.stringColumn("person").asSet();

		filteredPersons = filteredPersons.where(
			filteredPersons.stringColumn("person").isNotIn(mobilePersons).and(filteredPersons.stringColumn("first_act_type").startsWith("home"))
		);

		for (Group group : groups) {
			String[] groupCols = group.columns.toArray(new String[0]);

			// result columns: one per group column, plus stat and score
			List<StringColumn> groupResultCols = Arrays.stream(groupCols).map(StringColumn::create).toList();
			StringColumn statCol = StringColumn.create("stat");
			DoubleColumn scoreCol = DoubleColumn.create("score");

			// one sub-table per group value (e.g. one per age class)
			List<Table> slices = new ArrayList<>(filteredPersons.splitOn(groupCols).asTableList());

			// same group order as writeScoreStats
			Comparator<Table> cmp = null;
			for (String c : groupCols) {
				Comparator<Table> next = Comparator.comparing((Table t) -> t.getString(0, c), BIN_ORDER);
				cmp = (cmp == null) ? next : cmp.thenComparing(next);
			}
			slices.sort(cmp);

			for (Table slice : slices) {
				DoubleColumn scores = slice.numberColumn("executed_score").asDoubleColumn()
					.removeMissing()
					.filter((double v) -> Double.isFinite(v) && v != 0.0);   // same filter as the distribution
				if (scores.isEmpty()) continue;

				double q1 = scores.quartile1();
				double median = scores.median();
				double q3 = scores.quartile3();
				double iqr = q3 - q1;
				double lowerFence = Math.max(q1 - 1.5 * iqr, scores.min());
				double upperFence = Math.min(q3 + 1.5 * iqr, scores.max());
				double[] values = {lowerFence, q1, median, q3, upperFence};

				for (int i = 0; i < statNames.length; i++) {
					for (int c = 0; c < groupCols.length; c++) {
						groupResultCols.get(c).append(slice.getString(0, groupCols[c]));
					}
					statCol.append(statNames[i]);
					scoreCol.append(values[i]);
				}
			}

			List<Column<?>> resultCols = new ArrayList<>(groupResultCols);
			resultCols.add(statCol);
			resultCols.add(scoreCol);
			Table result = Table.create(resultCols.toArray(new Column<?>[0]));

			String name = String.join("_", group.columns);
			result.write().csv(output.apply(name).toFile());
		}
	}

	void writeDistribution(Table filteredPersons, Function<String, Path> output){
    	DoubleColumn all = filteredPersons.numberColumn("executed_score").asDoubleColumn()
			.removeMissing()
			.filter((double v) -> Double.isFinite(v) && v != 0.0);

		int n = all.size();
		double q1 = all.quartile1();
		double q3 = all.quartile3();
		double iqr = q3 - q1;

		double h = 2 * iqr / Math.cbrt(n);
		double width;
		if (h <= 0) {
			width = 1.0;
		} else {
			double magnitude = Math.pow(10, Math.floor(Math.log10(h)));
			double factor = h / magnitude;
			width = (factor < 1.5 ? 1 : factor < 3.5 ? 2 : factor < 7.5 ? 5 : 10) * magnitude;
		}

		long kMin = (long) Math.floor(all.min() / width);
		long kMax = (long) Math.floor(all.max() / width);
		long kLow = kMin, kHigh = kMax;
		if (iqr > 0) {
			kLow = Math.max(kMin, (long) Math.floor((q1 - 3 * iqr) / width));
			kHigh = Math.min(kMax, (long) Math.floor((q3 + 3 * iqr) / width));
		}
		int binCount = (int) (kHigh - kLow + 1);
		boolean lowOverflow = kMin < kLow;
		boolean highOverflow = kMax > kHigh;

		NumericColumn<?> scoreCol = filteredPersons.numberColumn("executed_score");

		for (Group group : groups) {
			String[] groupCols = group.columns.toArray(new String[0]);
			List<Column<?>> cols = Arrays.stream(groupCols).<Column<?>>map(filteredPersons::column).toList();

			// 2) Count per group value (key = one value per group column)
			Map<List<String>, long[]> counts = new HashMap<>();
			Map<List<String>, Integer> totals = new HashMap<>();

			rows:
			for (int i = 0; i < filteredPersons.rowCount(); i++) {
				if (scoreCol.isMissing(i)) continue;
				double v = scoreCol.getDouble(i);
				if (!Double.isFinite(v) || v == 0.0) continue;          // same filter as overall chart

				List<String> key = new ArrayList<>(cols.size());
				for (Column<?> col : cols) {
					if (col.isMissing(i)) continue rows;                // skip persons without group value
					key.add(col.getString(i));
				}

				long k = Math.max(kLow, Math.min(kHigh, (long) Math.floor(v / width)));
				counts.computeIfAbsent(key, x -> new long[binCount])[(int) (k - kLow)]++;
				totals.merge(key, 1, Integer::sum);
			}

			// 3) Same group order as writeScoreStats
			Comparator<List<String>> cmp = null;
			for (int c = 0; c < groupCols.length; c++) {
				final int idx = c;
				Comparator<List<String>> next = Comparator.comparing((List<String> key) -> key.get(idx), BIN_ORDER);
				cmp = (cmp == null) ? next : cmp.thenComparing(next);
			}
			List<List<String>> keys = new ArrayList<>(counts.keySet());
			keys.sort(cmp);

			// 4) Write CSV: one row per group value and bin
			String name = String.join("_", group.columns);
			try (BufferedWriter w = IOUtils.getBufferedWriter(output.apply(name).toString())) {
				w.write(String.join(",", groupCols) + ",bin_lower,bin_upper,bin_center,label,count,share");
				w.newLine();
				for (List<String> key : keys) {
					String groupCells = key.stream()
						.map(s -> s.contains(",") ? "\"" + s + "\"" : s)
						.collect(Collectors.joining(","));
					long[] c = counts.get(key);
					int total = totals.get(key);
					for (int b = 0; b < binCount; b++) {
						double lo = round((kLow + b) * width);
						double up = round(lo + width);
						String label = (b == 0 && lowOverflow) ? "< " + fmt(up)
							: (b == binCount - 1 && highOverflow) ? ">= " + fmt(lo)
							: fmt(lo) + " bis unter " + fmt(up);
						w.write(String.format(Locale.ROOT, "%s,%s,%s,%s,%s,%d,%.6f",
							groupCells, fmt(lo), fmt(up), fmt(round(lo + width / 2)), label, c[b], (double) c[b] / total));
						w.newLine();
					}
				}
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		}
	}

	/**
	 * Sort order for category labels: numeric bins by their leading number (0-12, 12-25, ..., 66+),
	 * all other labels alphabetically after them.
	 */
	private static final Pattern LEADING_INT = Pattern.compile("^\\d+");

	private static final Comparator<String> BIN_ORDER = Comparator.comparingInt((String s) -> {
		Matcher m = LEADING_INT.matcher(s.trim());
		return m.find() ? Integer.parseInt(m.group()) : Integer.MAX_VALUE;
	}).thenComparing(Comparator.naturalOrder());

	private record Group(List<String> columns) {}

	private static double round(double x) {
		return Math.round(x * 1e9) / 1e9;
	}

	private static String fmt(double x) {
		return BigDecimal.valueOf(x).stripTrailingZeros().toPlainString();
	}
}
