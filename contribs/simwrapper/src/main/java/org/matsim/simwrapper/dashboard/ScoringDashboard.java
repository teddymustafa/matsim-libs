package org.matsim.simwrapper.dashboard;

import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import org.matsim.application.analysis.population.ScoringAnalysis;

import org.matsim.simwrapper.*;
import org.matsim.simwrapper.viz.*;
import tech.tablesaw.plotly.components.Axis;
import tech.tablesaw.plotly.traces.BarTrace;
import tech.tablesaw.plotly.traces.BoxTrace;


import java.util.*;

public class ScoringDashboard implements Dashboard {

	private static final String TAB_GROUPS = "By Groups";

	/**
	 * Group columns written by ScoringAnalysis (placeholder %s in person_scorestats_%s.csv).
	 */
	private static final List<String> CATEGORIES = List.of("age", "income", "economic_status", "employment");

	private static final List<String> SUBPOPGROUPS= List.of("person","freight","commercialPersonTraffic","commercialPersonTraffic_service","goodsTraffic");

	private static final Logger log = LogManager.getLogger(ScoringDashboard.class);

	private final List<String> args = new ArrayList<>();


	@Override
	public void configure(Header header, Layout layout, SimWrapperConfigGroup configGroup) {
		header.title = "Scoring";
		header.description = "An overview of Agent's scoring based on subpopulations and its groups";

		String[] a = args.toArray(new String[0]);

		createOverviewTab(layout, a);
		createGroupedTab(layout, a);
	}

	private void createOverviewTab(Layout layout, String[] a) {

			layout.row("scoring-intro", "Overview").el(TextBlock.class, (viz, data) -> {
				viz.backgroundColor = "transparent";
				viz.content = """
        ## **Information**
        These charts show agent scores from a single simulation run, excluding stay-at-home agents.
        Compare groups with care, since scores depend on the scoring configuration and are not a direct measure of well-being.

        ### How to read the box plot
        - The line inside the box is the middle score (median): half of the agents score higher and half score lower.
        - The box holds the middle half of all scores.
        - A taller box means scores differ more from person to person.
        - The lines above and below the box (whiskers) show how far scores typically reach, up to 1.5 times the box height. More extreme scores are not shown.

        ### Why the Freedman-Diaconis rule?
        A histogram sorts scores into ranges, shown as bars. The width of those ranges matters:

        - If the bars are too wide, important details disappear.
        - If the bars are too narrow, the chart looks jagged and is hard to read.

        The Freedman-Diaconis rule picks a suitable width from the data instead of by guesswork.

        - It looks at how widely the middle half of the scores is spread: more spread gives wider bars.
        - It looks at the number of people: more people allow narrower bars and more detail.
        - A few unusually high or low scores have little effect on the width.

        Formula: **h = 2 · IQR / ∛n**

        h = bar width, IQR = height of the box, n = number of people
        """;
			});
		layout.row("first", "Overview").el(Plotly.class, (viz, data) -> {
		viz.title = "Box-and-Whisker Plot by Subpopulations";
//		viz.description = "Box = middle half of agents, line = median, whiskers = 1.5 · IQR. Agents with score 0 excluded.";
		viz.layout = tech.tablesaw.plotly.components.Layout.builder()
				.xAxis(Axis.builder().title("Subpopulation").build())
				.yAxis(Axis.builder().title("Score").build())
				.build();

		viz.addTrace(
				BoxTrace.builder(Plotly.OBJ_INPUT, Plotly.INPUT).build(),
				viz.addDataset(data.compute(ScoringAnalysis.class, "score_boxstats.csv"))
				   .mapping()
				   .x("subpopulation")
				   .y("score"));
		});


		for (String s : SUBPOPGROUPS) {
			layout.row("dist_" + s, "Overview")
				.el(Plotly.class, (viz, data) -> {
					viz.title = "Score Distribution Histogram: " + s;
					viz.description = "Stay at home persons are excluded.";
					viz.height = 6d;

					viz.layout = tech.tablesaw.plotly.components.Layout.builder()
						.xAxis(Axis.builder().title("Punktzahl").build())
						.yAxis(Axis.builder().title("Anteil Personen").build())
						.showLegend(false)
						.build();

					Plotly.DataMapping ds = viz.addDataset(
							data.computeWithPlaceholder(ScoringAnalysis.class, "score_distribution_%s.csv", s, a))
						.mapping()
						.x("bin_lower")
						.y("count");

					viz.addTrace(BarTrace.builder(Plotly.OBJ_INPUT, Plotly.INPUT).build(), ds);
				});
		}

	}

	/**
	 * Tab "By Groups": same pattern as TripDashboard#createGroupedTab.
	 * For each category (age, income): header, elasticity share, elasticity distance distribution.
	 */
	private void createGroupedTab(Layout layout, String[] a) {

		for (String cat : CATEGORIES) {

			String label = StringUtils.capitalize(cat);   // "Age", "Income"

			layout.row("category_header_" + cat, TAB_GROUPS)
				.el(TextBlock.class, (viz, data) -> {
					viz.content = "## **"+ "Distribution by: " + label + "**";
					viz.backgroundColor = "transparent";
				});

			layout.row("category_box_" + cat, TAB_GROUPS)
				.el(Plotly.class, (viz, data) -> {
					viz.title = "Box-and-Whisker Plot";
//					viz.description = "Box = middle half, line = median, whiskers = 1.5 · IQR.";
					viz.height = 6d;
					viz.layout = tech.tablesaw.plotly.components.Layout.builder()
						.yAxis(Axis.builder().title("Score").build())
						.build();

					viz.addTrace(
						BoxTrace.builder(Plotly.OBJ_INPUT, Plotly.INPUT).build(),
						viz.addDataset(data.computeWithPlaceholder(ScoringAnalysis.class, "person_scorestats_per_%s.csv", cat, a))
							.mapping()
							.x(cat)
							.y("score"));
				});


			layout.row("category_2_" + cat, TAB_GROUPS)
				.el(Plotly.class, (viz, data) -> {

					viz.title = "Score Distribution Histogram";
					viz.description = "Stay at home agents are excluded";
					viz.height = 6d;
					viz.interactive = Plotly.Interactive.dropdown;          // one group visible at a time

					viz.layout = tech.tablesaw.plotly.components.Layout.builder()
						.xAxis(Axis.builder().title("Punktzahl").build())
						.yAxis(Axis.builder().title("Anteil Personen").build())
						.build();

					Plotly.DataMapping ds = viz.addDataset(
							data.computeWithPlaceholder(ScoringAnalysis.class, "person_score_distribution_per_%s.csv", cat, a))
						.mapping()
						.name(cat)          // one trace per group value → one dropdown entry each
						.x("bin_lower")         // "19 bis unter 20" in the tooltip instead of the bin centre
						.y("count");        // share within the group, so groups of different size are comparable

					viz.addTrace(BarTrace.builder(Plotly.OBJ_INPUT, Plotly.INPUT).build(), ds);
				});
		}
	}
}
