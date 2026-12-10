package org.matsim.application.analysis.population;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jspecify.annotations.NonNull;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.events.handler.PersonStuckEventHandler;
import org.matsim.api.core.v01.population.Person;
import org.matsim.application.CommandSpec;
import org.matsim.application.MATSimAppCommand;
import org.matsim.application.options.CsvOptions;
import org.matsim.application.options.InputOptions;
import org.matsim.application.options.OutputOptions;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.events.EventsUtils;
import org.matsim.core.utils.io.IOUtils;
import picocli.CommandLine;

import tech.tablesaw.api.*;
import tech.tablesaw.io.csv.CsvReadOptions;

import static org.matsim.contrib.common.conventions.vsp.SubpopulationDefaultNames.SUBPOP_PERSON;


import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

@CommandLine.Command(name = "scoring", description = "Calculates various scoring related metrics.")
@CommandSpec(
	requires = {"persons.csv"},
	produces = {
		"avgscorestats.csv", "person_avgscorestats_mode.csv", "person_avgscorestats_per_%s.csv", "person_scorestats_%s.csv"
	}
)

public class ScoringAnalysis implements MATSimAppCommand {

	private static final Logger log = LogManager.getLogger(ScoringAnalysis.class);

	// how could we make this more generic? We might have scenarios with different
	// attributes and then this will fail. Maybe look into "TripBySociodemographicGroupsAnalysis"
	// Although we do not have a ref-file here the concept might be applicable.
	// [X] Something like --group-by age=0-12,12-18,18-25,...;employment and then use the class
	// [X] "Category" DR20261103

	private static final String AGE = "age";
	private static final String INCOME = "income";
	private static final String SUBPOPULATION = "subpopulation";

	@CommandLine.Mixin
	private final InputOptions input = InputOptions.ofCommand(ScoringAnalysis.class);
	@CommandLine.Mixin
	private final OutputOptions output = OutputOptions.ofCommand(ScoringAnalysis.class);

	// This is never used //DR2026-11-30
	@CommandLine.Option(names = "--subpopulation", split = ",", defaultValue = "person,freight",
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
			// why do we define a Type for only a few of the columns?  // DR2026-11-30
//			.columnTypesPartial(Map.of(
//				SUBPOP_PERSON, ColumnType.STRING,
//				AGE, ColumnType.DOUBLE,
//				INCOME, ColumnType.DOUBLE,
//				SUBPOPULATION, ColumnType.STRING))
			.sample(false)
			.separator(CsvOptions.detectDelimiter(input.getPath("persons.csv"))).build());

		Table aggrPersons= persons.where(persons.stringColumn(SUBPOPULATION).isEqualTo(SUBPOP_PERSON));
		System.out.println(aggrPersons);

		ScoringBySociodemographicGroupsAnalysis sociodemographicGroups = null;
		if(groupBy != null){
			sociodemographicGroups = new ScoringBySociodemographicGroupsAnalysis(groupBy);
			sociodemographicGroups.groupPersons(persons);
		}

		// WRITE GROUPED AVGSCORESTATS PER PERSONGROUPS
		if (sociodemographicGroups != null) {
			Table filteredForPersons = persons.where(
				persons.stringColumn(SUBPOPULATION).isEqualTo(SUBPOP_PERSON));
			sociodemographicGroups.writeScoreStats(filteredForPersons,(g) -> output.getPath("person_avgscorestats_per_%s.csv", g));
		}

		// WRITE AVGSCORESTATS FOR ALL
		writeAvgScoreStats(persons);
		writeDistribution(aggrPersons);

		return 0;
	}

	private void writeAvgScoreStats(Table persons) throws IOException{
		Path out = output.getPath("avgscorestats.csv");

		StringColumn groupColResult = StringColumn.create("subpopulation");
		DoubleColumn scoreColResult = DoubleColumn.create("average_score");


		for (String s:subpopulations){
			Table subset = persons.where(persons.stringColumn(SUBPOPULATION).isEqualTo(s));
			double mean = subset.numberColumn("executed_score").mean();

			groupColResult.append(s);
			scoreColResult.append(mean);
		}

		Table result = Table.create(groupColResult, scoreColResult);
		if (out.getParent() != null) {
			Files.createDirectories(out.getParent());
		}
		result.write().csv(out.toString());
	}

	private void writeDistribution(Table aggrPersons) throws IOException{
		double width;
		DoubleColumn scores = aggrPersons.numberColumn("executed_score").asDoubleColumn().removeMissing();
		int totalPersons = aggrPersons.row();

		int n = scores.size();

		double q1 = scores.quartile1();
		double median = scores.median();
		double q3 = scores.quartile3();
		double iqr = q3 - q1;
		System.out.println(q1);
		System.out.println(median);
		System.out.println(q3);

		double h = 2 * iqr / Math.cbrt(n);
		if (h <= 0) {
            width = 1.0;                                 // (almost) all scores identical
        } else {
            double magnitude = Math.pow(10, Math.floor(Math.log10(h)));
            double factor = h / magnitude;
            double rounded = factor < 1.5 ? 1 : factor < 3.5 ? 2 : factor < 7.5 ? 5 : 10;
            width = rounded * magnitude;
        }

		//determining which bins exist
	}

}


