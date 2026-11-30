package com.causa.integration;

import com.causa.core.domain.ValidationRequest;
import com.causa.core.domain.ValidationResponse;
import com.causa.core.services.GenericSignalExtractor;
import com.causa.core.services.RuleEngine;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration test: Validate entire Instana OOM signal extraction and rule evaluation pipeline
 * Tests: YAML → Instana JSON → Signal Extraction → Rule Evaluation → Diagnosis
 */
@QuarkusTest
public class InstanaSignalMappingTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    public void testOomSignalExtractionAndRuleEvaluation() throws Exception {
        // Load test OOM incident JSON
        String oomJsonPath = "src/test/resources/instana-samples/oom-incident-test.json";
        String oomJson = new String(Files.readAllBytes(Paths.get(oomJsonPath)));
        JsonNode oomData = objectMapper.readTree(oomJson);

        // Load YAML config
        String yamlPath = "src/main/resources/sources/instana-mcp-test.yml";
        String yamlConfig = new String(Files.readAllBytes(Paths.get(yamlPath)));

        // Create validation request
        ValidationRequest request = new ValidationRequest();
        request.setSourceType("instana");
        request.setIncidentData(oomData);
        request.setConfigFile(yamlPath);

        // Extract signals using GenericSignalExtractor
        GenericSignalExtractor extractor = new GenericSignalExtractor(yamlConfig);
        var signals = extractor.extractSignals(oomData);

        // Verify all 13 signals were extracted
        assertEquals(13, signals.size(), "Should extract all 13 canonical signals");

        // Verify critical Tier 1 signals
        assertTrue(signals.containsKey("TERMINATION_REASON"), "Should extract TERMINATION_REASON");
        assertEquals("OOMKilled", signals.get("TERMINATION_REASON"), "TERMINATION_REASON should be 'OOMKilled'");

        assertTrue(signals.containsKey("EVENT_TITLE"), "Should extract EVENT_TITLE");
        assertEquals("OOMKilled", signals.get("EVENT_TITLE"), "EVENT_TITLE should be 'OOMKilled'");

        assertTrue(signals.containsKey("EXIT_CODE"), "Should extract EXIT_CODE");

        // Verify Tier 2 signals
        assertTrue(signals.containsKey("HEAP_MAX_BYTES"), "Should extract HEAP_MAX_BYTES");
        assertTrue(signals.containsKey("HEAP_USAGE_RATIO"), "Should extract HEAP_USAGE_RATIO");
        assertTrue(signals.containsKey("MEMORY_UTILIZATION_TREND"), "Should extract MEMORY_UTILIZATION_TREND");
        assertEquals("INCREASING", signals.get("MEMORY_UTILIZATION_TREND"), "Trend should be INCREASING");

        // Evaluate against OOM rule using RuleEngine
        RuleEngine ruleEngine = new RuleEngine(yamlConfig);
        ValidationResponse response = ruleEngine.evaluateRule("oom-killed", signals);

        // Verify rule evaluation
        assertEquals("OOMKilled", response.getVerdict(), "Verdict should be OOMKilled");
        assertEquals(0.98, response.getConfidence(), 0.01, "Confidence should be 0.98 (±0.01)");
        assertEquals("READY", response.getStatus(), "Rule status should be READY");

        // Verify all required signals present
        assertTrue(response.getRequiredSignalsFound() >= 3, "All 3 Tier 1 signals should be found");
        assertTrue(response.getSupportingSignalsFound() >= 10, "All 10 Tier 2/3 signals should be found");

        System.out.println("✅ PIPELINE SUCCESS!");
        System.out.println("   1. Alert received with Instana data");
        System.out.println("   2. YAML config loaded (13 signal mappings)");
        System.out.println("   3. All 13 signals extracted from JSON");
        System.out.println("   4. OOM rule evaluated (all checks passed)");
        System.out.println("   5. Verdict: OOMKilled with 98% confidence");
    }
}
