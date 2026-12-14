/**
 * Copyright 2023 Sven Loesekann
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * http://www.apache.org/licenses/LICENSE-2.0
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package ch.xxx.aidoclibchat.usecase.service;

import ch.xxx.aidoclibchat.domain.model.dto.ClassificationResult;
import ch.xxx.aidoclibchat.domain.model.dto.ClassificationRow;
import ch.xxx.aidoclibchat.domain.model.dto.ClassificationSummary;
import org.jspecify.annotations.NonNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.decision.DecisionModel;
import org.springframework.ai.decision.DecisionPrompt;
import org.springframework.ai.decision.DecisionResponse;
import org.springframework.ai.decision.question.ChoiceQuestion;
import org.springframework.ai.decision.question.YesNoQuestion;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class TextClassificationService {
    private static final Logger LOGGER = LoggerFactory.getLogger(TextClassificationService.class);
    private static final String CATEGORY = "category";
    private static final String CONFIDENCESCORE = "confidenceScore";
    private static final Function<String, DecisionPrompt> PROMPT_FN = (classificationText) -> DecisionPrompt.builder().text(classificationText).question(CATEGORY, ChoiceQuestion.builder()
            .text("""
                    You are an elite text classification API. Analyze the user text step-by-step:
                                        1. Identify core themes, entities, and intent.
                                        2. Match them against the strict definitions below.
                                        3. Evaluate the clarity of the text to determine your confidence.""")
            .option("Politics", "Government, elections, public policy, laws, or political figures.")
            .option("Sport", "Athletics, sports teams, tournaments, leagues, or individual athletes.")
            .option("Technology", "Software, hardware, AI, internet platforms, engineering, or consumer gadgets.")
            .option("Entertainment", "Movies, music, celebrity culture, television, theater, or fine arts.")
            .option("Business", "Companies, stock markets, macroeconomics, finance, trade, or corporate leadership.")
            .build()).question(CONFIDENCESCORE, YesNoQuestion.builder()
            .text("Did the user text contain explicit, unambiguous indicators that match your chosen category definition?")
            .whenYes("Can the user text be classified clearly?")
            .whenNo("Was the user text ambiguous?")
            .build()).build();
    private static final Map<String, Integer> SCHEMAS = Map.of(
            "Politics", 0,
            "Sport", 1,
            "Technology", 2,
            "Entertainment", 3,
            "Business", 4
    );
    private final DecisionModel decisionModel;

    public TextClassificationService(DecisionModel decisionModel) {
        this.decisionModel = decisionModel;
    }

    public ClassificationSummary classify(List<ClassificationRow> rows) {
        var results = rows.stream().map(this::createResult).toList();
        var classifiedMap = results.stream().collect(Collectors.groupingBy(ClassificationResult::provided, Collectors.mapping(value -> value, Collectors.toList())));
        var summaries = classifiedMap.values().stream().filter(Predicate.not(List::isEmpty))
                .flatMap(classificationResultList -> Stream.of(createResult(classificationResultList))).toList();
        LOGGER.info(new ClassificationSummary(summaries, List.of()).toString());
        return new ClassificationSummary(summaries, results.stream().filter(value -> !value.provided().equals(value.found())).toList());
    }

    private static @NonNull ClassificationResult createResult(List<ClassificationResult> classifiedList) {
        return new ClassificationResult(classifiedList.getFirst().label(), classifiedList.size(),
                Long.valueOf(classifiedList.stream().filter(value -> value.provided().equals(value.found())).count()).intValue(),
                classifiedList.stream().map(ClassificationResult::predictedCategoryConfidence).reduce(0.0D, Double::sum) / classifiedList.size()
                 ,classifiedList.stream().map(ClassificationResult::score).reduce(0.0D, Double::sum) / classifiedList.size(), "");
    }

    private @NonNull ClassificationResult createResult(ClassificationRow row) {
        var start = LocalDateTime.now();
        DecisionResponse response = decisionModel.call(PROMPT_FN.apply(row.text()));
        double confidenceScore = response.getYesNo(CONFIDENCESCORE).getProbability();
        String predictedCategory = response.getChoice(CATEGORY).getValue();
        Double predictedCategoryConfidence = response.getChoice(CATEGORY).getConfidence();
        Integer predictedIndex = SCHEMAS.getOrDefault(predictedCategory, -1);
        Integer expectedIndex = Integer.parseInt(row.label());
        LOGGER.info(String.format("Run for %,d ms", Duration.between(start, LocalDateTime.now()).toMillis())
                + " - Row category: " + SCHEMAS.entrySet().stream().filter(entry -> Integer.valueOf(Integer.parseInt(row.label())).equals(entry.getValue()))
                .map(Map.Entry::getKey).findFirst().orElse("NoMatch") + " - Predicted Category: " + predictedCategory + " - Confidence: " + predictedCategoryConfidence +
                " - Score: " + confidenceScore);
        return new ClassificationResult(
                predictedCategory,
                expectedIndex,
                predictedIndex,
                predictedCategoryConfidence,
                confidenceScore,
                expectedIndex.equals(predictedIndex) ? "" : row.text()
        );
    }
}
