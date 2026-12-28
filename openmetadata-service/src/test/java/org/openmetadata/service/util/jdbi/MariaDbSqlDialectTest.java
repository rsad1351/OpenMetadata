/*
 *  Copyright 2026 Collate
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *  http://www.apache.org/licenses/LICENSE-2.0
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
package org.openmetadata.service.util.jdbi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MariaDbSqlDialectTest {
  private String rewrite(String sql) {
    return MariaDbSqlDialect.rewrite(sql, "utf8mb4_unicode_ci");
  }

  @Test
  void preservesLiteralsAndParameters() {
    String sql = "SELECT 'CAST(:id AS JSON)', :id FROM t WHERE name = :name";
    assertEquals(sql, rewrite(sql));
  }

  @Test
  void supportsMySqlJsonOperators() {
    assertEquals(
        "SELECT JSON_UNQUOTE(JSON_EXTRACT(t.json, '$.name')) FROM t",
        rewrite("SELECT t.json->>'$.name' FROM t"));
    assertEquals("SELECT JSON_EXTRACT(:doc, '$')", rewrite("SELECT CAST(:doc AS JSON)"));
  }

  @Test
  void usesTheGeneratedColumnForPipelineLookups() {
    String ddl =
        rewrite(
            "CREATE INDEX idx_entity_relationship_pipeline_relation ON entity_relationship ((CAST(JSON_UNQUOTE(JSON_EXTRACT(json,'$.pipeline.id')) AS CHAR(36))), relation)");
    assertTrue(ddl.contains("ADD COLUMN IF NOT EXISTS pipelineLineageId"));
    assertEquals(
        "SELECT r.pipelineLineageId FROM entity_relationship r",
        rewrite("SELECT r.json->>'$.pipeline.id' FROM entity_relationship r"));
  }

  @Test
  void preservesOffsetPagination() {
    assertEquals(
        "SELECT `offset` FROM change_event LIMIT 20 OFFSET 10",
        rewrite("SELECT offset FROM change_event LIMIT 20 OFFSET 10"));
  }
}
