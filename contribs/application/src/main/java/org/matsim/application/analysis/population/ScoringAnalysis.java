package org.matsim.application.analysis.population;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.application.CommandSpec;
import org.matsim.application.MATSimAppCommand;
import org.matsim.application.options.CsvOptions;
import org.matsim.application.options.InputOptions;
import org.matsim.application.options.OutputOptions;
import org.matsim.core.utils.io.IOUtils;
import picocli.CommandLine;

import tech.tablesaw.api.*;
import tech.tablesaw.io.csv.CsvReadOptions;
import tech.tablesaw.selection.Selection;

import static org.matsim.contrib.common.conventions.vsp.SubpopulationDefaultNames.SUBPOP_PERSON;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

@CommandLine.Command(name = "scoring", description = "Calculates various scoring related metrics.")
@CommandSpec(
	requires = {"persons.csv", "trips.csv"},
	produces = {
		"score_boxstats.csv", "person_avgscorestats_mode.csv", "person_scorestats_per_%s.csv", "person_scorestats_%s.csv", "score_distribution.csv", "person_score_distribution_per_%s.csv", "score_distribution_%s.csv"
	}
)

public class ScoringAnalysis implements MATSimAppCommand {

	private static final Logger log = LogManager.getLogger(ScoringAnalysis.class);

	// how could we make this more generic? We might have scenarios with different
	// attributes and then this will fail. Maybe look into "TripBySociodemographicGroupsAnalysis"
	// Although we do not have a ref-file here the concept might be applicable.
	// [X] Something like --group-by age=0-12,12-18,18-25,...;employment and then use the class
	// [X] "Category" DR20261103
	private static final int MAX_BINS = 10_000;
	private static final String AGE = "age";
	private static final String INCOME = "income";
	private static final String SUBPOPULATION = "subpopulation";

	@CommandLine.Mixin
	private final InputOptions input = InputOptions.ofCommand(ScoringAnalysis.class);
	@CommandLine.Mixin
	private final OutputOptions output = OutputOptions.ofCommand(ScoringAnalysis.class);

	// This is never used //DR2026-11-30
	@CommandLine.Option(names = "--subpopulation", split = ",", defaultValue = "person,freight,commercialPersonTraffic,commercialPersonTraffic_service,goodsTraffic",
		description = "Subpopulation to analyse; its scoring parameters are used")
	private List<String> subpopulations;

	// - The description is a little bit misleading, subpopulations should be defined in line 80. Here we analyze by sociodemographic groups
	// - I am not sure if we should define a default here, since we don't know which attributes exist in a scenario
	// DR2026-11-30
	@CommandLine.Option(names = "--group-by", description = "Define the sociodemographic groups for the analysis of the person traffic." +
		"split them by ','. and different groups are separated by ';'. The analysis output will be for the given groups."
		, defaultValue =
			"age=0-12,12-25,25-35,35-66,66+;" +
			"income=0-1000,1000-1250,1250-1500,1500-1750,1750-2000,2000-2500,2500-3000,3000-3500,3500+;" +
			"employment=trainee,child,homemaker,retiree,unemployed,school,student,job_full_time,job_part_time,other;" +
			"economic-status=very_low,low,medium,high,very_high"
		)
	private String groupBy;
	private static Set<String> personGroups = Set.of();

	private void setGroupBy(String groupBy){
		this.groupBy = groupBy;
		personGroups = getGroupNames(groupBy);
	}

	public static Set<String> getPersonGroups(){
		return personGroups;
	}

	public static Set<String> getGroupNames(String groupBy){
		Set<String> names = new LinkedHashSet<>();
		for(String group : groupBy.split(";")){
			if(group.isBlank()) continue;
			String[] kv = group.split("=", 2);
			if(kv.length != 2)
				throw new IllegalArgumentException("Invalid group definition: '" + group + "'");
			names.add(kv[0].trim());
		}
		return Collections.unmodifiableSet(names);
	}



	public static void main(String[] args) {
		new ScoringAnalysis().execute(args);
	}

	@Override
	public Integer call() throws Exception {

		Table persons = Table.read().csv(CsvReadOptions.builder(IOUtils.getBufferedReader(input.getPath("persons.csv")))
			.sample(false)
			.separator(CsvOptions.detectDelimiter(input.getPath("persons.csv"))).build());

		Table trips = Table.read().csv(CsvReadOptions.builder(IOUtils.getBufferedReader(input.getPath("trips.csv")))
			.sample(false)
			.separator(CsvOptions.detectDelimiter(input.getPath("trips.csv"))).build());

		ScoringBySociodemographicGroupsAnalysis sociodemographicGroups = null;
		if(groupBy != null){
			sociodemographicGroups = new ScoringBySociodemographicGroupsAnalysis(groupBy);
			sociodemographicGroups.groupPersons(persons);
		}

		// WRITE GROUPED AVGSCORESTATS PER PERSONGROUPS
		if (sociodemographicGroups != null) {
			Table filteredForPersons = persons.where(
				persons.stringColumn(SUBPOPULATION).isEqualTo(SUBPOP_PERSON));
			sociodemographicGroups.writeScoreStats(filteredForPersons, trips,(g) -> output.getPath("person_scorestats_per_%s.csv", g));
			sociodemographicGroups.writeDistribution(filteredForPersons,(g) -> output.getPath("person_score_distribution_per_%s.csv", g));
		}


		// WRITE AVGSCORESTATS FOR ALL
//		writeAvgScoreStats(persons);
		writeDistribution(persons,trips);
		writeBoxStats(persons);

		return 0;
	}

//	private void writeAvgScoreStats(Table persons) throws IOException{
//		Path out = output.getPath("avgscorestats.csv");
//
//		StringColumn groupColResult = StringColumn.create("subpopulation");
//		DoubleColumn scoreColResult = DoubleColumn.create("average_score");
//
//
//		for (String s:subpopulations){
//			Table subset = persons.where(persons.stringColumn(SUBPOPULATION).isEqualTo(s));
//			double mean = subset.numberColumn("executed_score").mean();
//
//			groupColResult.append(s);
//			scoreColResult.append(mean);
//		}
//
//		Table result = Table.create(groupColResult, scoreColResult);
//		if (out.getParent() != null) {
//			Files.createDirectories(out.getParent());
//		}
//		result.write().csv(out.toString());
//	}

	private void writeBoxStats(Table persons) throws IOException {
		Path out = output.getPath("score_boxstats.csv");

		StringColumn subpopCol = StringColumn.create("subpopulation");
		StringColumn statCol = StringColumn.create("stat");
		DoubleColumn scoreCol = DoubleColumn.create("score");

		for (String s : subpopulations) {
			Table subset = persons.where(persons.stringColumn(SUBPOPULATION).isEqualTo(s));
			DoubleColumn scores = subset.numberColumn("executed_score").asDoubleColumn()
					.removeMissing()
					.filter((double v) -> Double.isFinite(v) && v != 0.0);   // same filter as the distribution
			if (scores.isEmpty()) continue;

			double q1 = scores.quartile1();
			double median = scores.median();
			double q3 = scores.quartile3();
			double iqr = q3 - q1;

			// whisker ends: 1.5 · IQR, but not beyond the real min / max
			double lowerFence = Math.max(q1 - 1.5 * iqr, scores.min());
			double upperFence = Math.min(q3 + 1.5 * iqr, scores.max());

			String[] stats = {"lower_fence", "q1", "median", "q3", "upper_fence"};
			double[] values = {lowerFence, q1, median, q3, upperFence};
			for (int i = 0; i < stats.length; i++) {
				subpopCol.append(s);
				statCol.append(stats[i]);
				scoreCol.append(values[i]);
			}
		}

		Table result = Table.create(subpopCol, statCol, scoreCol);
		if (out.getParent() != null) {
			Files.createDirectories(out.getParent());
		}
		result.write().csv(out.toString());
	}

	//TODO: filter alle stayathome Agenten mithilfe von trips.csv ausfiltern. Stayathome Agenten mit score != 0 ??
	private void writeDistribution(Table persons, Table trips) throws IOException {

		Set<String> mobilePersons = trips.stringColumn("person").asSet();
//
//		persons = persons.where(
//			persons.stringColumn("person").isNotIn(mobilePersons).and(persons.stringColumn("first_act_type").startsWith("home"))
//		);

		for(String s:subpopulations){
			Table aggrPersons= persons.where(persons.stringColumn(SUBPOPULATION).isEqualTo(s));

			Selection stayHome = aggrPersons.stringColumn("person").isNotIn(mobilePersons)
            .and(aggrPersons.stringColumn("first_act_type").startsWith("home"));

			int total = aggrPersons.rowCount();
			aggrPersons = aggrPersons.dropWhere(stayHome);
			int stayHomeCount = total - aggrPersons.rowCount();

			double width;
			DoubleColumn scores = aggrPersons.numberColumn("executed_score").asDoubleColumn().removeMissing()
				.filter((double v) -> Double.isFinite(v) && v != 0.0); //removes agents with 0 executed_score

			int n = scores.size();

			// Quartiles and IQR
			double q1 = scores.quartile1();
	//		double median = scores.median();
			double q3 = scores.quartile3();
			double iqr = q3 - q1;

			// Bin Width after Freedman-Diaconis
			double h = 2 * iqr / Math.cbrt(n);
			if (h <= 0) {
				width = 1.0;                                 // (almost) all scores identical
			} else {
				double magnitude = Math.pow(10, Math.floor(Math.log10(h)));
				double factor = h / magnitude;
				double rounded = factor < 1.5 ? 1 : factor < 3.5 ? 2 : factor < 7.5 ? 5 : 10;
				width = rounded * magnitude;
			}

			// 4) Bin range: lowest to highest score, but not beyond the 3IQR fences
			long kLow = (long) Math.floor(scores.min() / width);
			long kHigh = (long) Math.floor(scores.max() / width);
			if (iqr > 0) {
				kLow = Math.max(kLow, (long) Math.floor((q1 - 3 * iqr) / width));
				kHigh = Math.min(kHigh, (long) Math.floor((q3 + 3 * iqr) / width));
			}
			int binCount = (int) (kHigh - kLow + 1);
			if (binCount > MAX_BINS) {
				throw new IllegalStateException("Too many bins (" + binCount + ") for width " + width + ". Score range: " + scores.min() + " .. " + scores.max());
			}

			//5 Count
			long[] counts = new long[binCount];
			int clippedLow = 0;
			int clippedHigh = 0;
			for (int i = 0; i < scores.size(); i++) {
				long k = (long) Math.floor(scores.getDouble(i) / width);
				if (k < kLow) {
					k = kLow;
					clippedLow++;
				}
				if (k > kHigh) {
					k = kHigh;
					clippedHigh++;
				}
				counts[(int) (k - kLow)]++;
			}

			try (BufferedWriter w = IOUtils.getBufferedWriter(output.getPath("score_distribution_%s.csv", s).toString())) {
				w.write("bin_lower,bin_upper,bin_center,label,count,share");
				w.newLine();
				for (int i = 0; i < binCount; i++) {
					double lo = round((kLow + i) * width);
					double up = round(lo + width);
					double center = round(lo + width / 2);

					// readable range for tooltips / tables; edge bins show that they are open-ended
					String label;
					if (i == 0 && clippedLow > 0) label = "< " + fmt(up);
					else if (i == binCount - 1 && clippedHigh > 0) label = ">= " + fmt(lo);
					else label = fmt(lo) + " to " + fmt(up);

					w.write(String.format(Locale.ROOT, "%s,%s,%s,%s,%d,%.6f",
						fmt(lo), fmt(up), fmt(center), label, counts[i], (double) counts[i] / n));
					w.newLine();
				}
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		}
	}

	private static double round(double x) {
		return Math.round(x * 1e9) / 1e9;
	}

	private static String fmt(double x) {
		return BigDecimal.valueOf(x).stripTrailingZeros().toPlainString();
	}

}


