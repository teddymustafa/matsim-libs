package org.matsim.simwrapper.dashboard;

import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import org.matsim.application.analysis.LogFileAnalysis;
import org.matsim.application.analysis.population.ScoringAnalysis;

import org.matsim.simwrapper.*;
import org.matsim.simwrapper.viz.*;
import tech.tablesaw.plotly.components.Axis;
import tech.tablesaw.plotly.traces.BarTrace;
import tech.tablesaw.plotly.traces.BoxTrace;
import tech.tablesaw.plotly.traces.ScatterTrace;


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
//		createDistributionTab(layout);
	}

	private void createOverviewTab(Layout layout, String[] a) {
		//TODO: versuche zu Box plot umzuwandeln (als letztes)
//		layout.row("first", "Overview").el(Bar.class, (viz, data) -> {
//			viz.title = "Average Score";
//			viz.x = "subpopulation";
//			viz.xAxisName = "Subpopulation";
//			viz.yAxisName = "Avg. Score";
//			viz.columns = List.of("average_score");
//			viz.dataset = data.compute(ScoringAnalysis.class, "avgscorestats.csv");
//
//		});
		layout.row("first", "Overview").el(Plotly.class, (viz, data) -> {
		viz.title = "Score by subpopulation";
		viz.description = "Box = middle half of agents, line = median, whiskers = 1.5 · IQR. Agents with score 0 excluded.";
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
					viz.title = "Score Distribution: " + s;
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

		// Hard coded categories? What would happen if we change groupedBy in the analysis? // DR2026-11-30
		for (String cat : CATEGORIES) {

			String label = StringUtils.capitalize(cat);   // "Age", "Income"

			layout.row("category_header_" + cat, TAB_GROUPS)
				.el(TextBlock.class, (viz, data) -> {
					viz.content = "## **" + label + "**";
					viz.backgroundColor = "transparent";
				});

//			layout.row("category_1_" + cat, TAB_GROUPS)
//				.el(Plotly.class, (viz, data) -> {
//
//					viz.title = "Average Score";
//					viz.description = "by " + label.toLowerCase();
//					viz.height = 6d;
//					viz.layout = tech.tablesaw.plotly.components.Layout.builder()
//						.yAxis(Axis.builder().title("Score").build())
//						.build();
//
//					Plotly.DataMapping ds = viz.addDataset(
//							data.computeWithPlaceholder(ScoringAnalysis.class, "person_avgscorestats_per_%s.csv", cat, a))
//						.mapping()// one panel per group
//						.x(cat)
//						.y("average_score");
//
//					viz.addTrace(BarTrace.builder(Plotly.OBJ_INPUT, Plotly.INPUT)
//						.build(), ds);
//				});

			layout.row("category_box_" + cat, TAB_GROUPS)
				.el(Plotly.class, (viz, data) -> {
					viz.title = "Score by Subpopulation";
					viz.description = "by " + label.toLowerCase() + ". Box = middle half, line = median, whiskers = 1.5 · IQR.";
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

					viz.title = "Score Distribution";
					viz.description = "after " + label + ".";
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
