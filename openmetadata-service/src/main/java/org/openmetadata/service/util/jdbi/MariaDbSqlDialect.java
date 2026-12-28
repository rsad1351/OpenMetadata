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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Rewrites rendered MySQL statements for MariaDB, keeping parameter bindings intact. */
final class MariaDbSqlDialect {
  private static final Pattern MYSQL_SYNTAX =
      Pattern.compile("->|\\b(?:CAST|JSON_VALUE|REGEXP_LIKE)\\s*\\(", Pattern.CASE_INSENSITIVE);
  private static final Pattern JSON_BOOLEAN_COMPARISON =
      Pattern.compile(
          "(?s)\\bJSON_EXTRACT\\s*\\(.*?[=<>]\\s*(?:TRUE|FALSE)\\b", Pattern.CASE_INSENSITIVE);
  private static final Pattern UNSIGNED_JSON_BOOLEAN_CAST =
      Pattern.compile(
          "CAST\\s*\\(\\s*(JSON_EXTRACT\\([^()]+\\))\\s+AS\\s+UNSIGNED\\s*\\)",
          Pattern.CASE_INSENSITIVE);
  private static final Pattern TABLE_DDL =
      Pattern.compile("\\b(?:CREATE|ALTER)\\s+TABLE\\b", Pattern.CASE_INSENSITIVE);
  private static final Pattern COMMON_TABLE_EXPRESSION =
      Pattern.compile("\\bWITH\\s+\\w+\\s+AS\\s*\\(", Pattern.CASE_INSENSITIVE);
  private static final Pattern CHANGE_EVENT =
      Pattern.compile("\\bchange_event\\b", Pattern.CASE_INSENSITIVE);
  private static final String MYSQL_DEFAULT_COLLATION = "utf8mb4_0900_ai_ci";
  private static final Pattern MYSQL_COLLATION =
      Pattern.compile("\\butf8mb4_0900_ai_ci\\b", Pattern.CASE_INSENSITIVE);
  private static final Pattern UTF8MB4_COLLATION = Pattern.compile("utf8mb4_[a-z0-9_]+");
  private static final Pattern ENTITY_RELATIONSHIP =
      Pattern.compile("\\bentity_relationship\\b", Pattern.CASE_INSENSITIVE);
  private static final Pattern OFFSET = Pattern.compile("\\boffset\\b", Pattern.CASE_INSENSITIVE);
  private static final Pattern PIPELINE_LINEAGE_INDEX =
      Pattern.compile(
          "\\A\\s*(?:--[^\\r\\n]*\\R\\s*)*CREATE\\s+INDEX\\s+idx_entity_relationship_pipeline_relation\\s+ON\\s+entity_relationship\\b",
          Pattern.CASE_INSENSITIVE);
  private static final String PIPELINE_LINEAGE_COLUMN = "pipelineLineageId";
  private static final String MARIADB_PIPELINE_LINEAGE_INDEX =
      """
      ALTER TABLE entity_relationship
        ADD COLUMN IF NOT EXISTS pipelineLineageId VARCHAR(36)
          CHARACTER SET utf8mb4 COLLATE utf8mb4_bin GENERATED ALWAYS AS
            (CAST(JSON_UNQUOTE(JSON_EXTRACT(json, '$.pipeline.id')) AS CHAR(36))) VIRTUAL,
        ADD INDEX IF NOT EXISTS idx_entity_relationship_pipeline_relation (pipelineLineageId, relation)
      """;
  private static final Pattern CHART_METRICS_MIGRATION =
      Pattern.compile(
          "(?s)\\A\\s*(?:--[^\\r\\n]*\\R\\s*)*UPDATE\\s+di_chart_entity\\s+SET\\b.*\\bJSON_OBJECTAGG\\(my_key, value\\)",
          Pattern.CASE_INSENSITIVE);
  private static final String MARIADB_CHART_METRICS_MIGRATION =
      """
      UPDATE di_chart_entity
      SET json = JSON_SET(
        JSON_REMOVE(json, '$.chartDetails.formula', '$.chartDetails.filter',
                    '$.chartDetails.function', '$.chartDetails.field', '$.chartDetails.treeFilter'),
        '$.chartDetails.metrics',
        JSON_ARRAY(JSON_EXTRACT((
          SELECT JSON_OBJECTAGG(metric, JSON_UNQUOTE(JSON_EXTRACT(
            di_chart_entity.json, CONCAT('$.chartDetails.', metric))))
          FROM JSON_TABLE('["formula","filter","function","field","treeFilter"]', '$[*]'
            COLUMNS (metric VARCHAR(20) PATH '$')) AS metric_keys
          WHERE JSON_EXTRACT(di_chart_entity.json, CONCAT('$.chartDetails.', metric)) IS NOT NULL
        ), '$')))
      WHERE JSON_EXTRACT(json, '$.chartDetails.metrics') IS NULL
      """;
  private static final Pattern TOKENS =
      Pattern.compile(
          "(?s)'(?:\\\\.|''|[^'\\\\])*'|\"(?:\\\\.|\"\"|[^\"\\\\])*\"|\\x60(?:\\x60\\x60|[^\\x60])*\\x60|/\\*.*?\\*/|--[^\\r\\n]*|#[^\\r\\n]*|->>|->|<>|!=|[\\w$]+|\\S");
  private static final Set<String> PREDICATE_CLAUSES =
      Set.of("WHERE", "ON", "HAVING", "WHEN", "SELECT");
  private static final Set<String> ASSIGNMENT_CLAUSES =
      Set.of("SET", "VALUES", "UPDATE", "THEN", "ELSE");
  private static final Set<String> NON_FUNCTIONS =
      Set.of("SELECT", "WHERE", "ON", "HAVING", "WHEN", "AND", "OR", "NOT", "IN", "AS");

  private MariaDbSqlDialect() {}

  static String rewrite(String sql, String collation) {
    if (PIPELINE_LINEAGE_INDEX.matcher(sql).find()) {
      return """
      ALTER TABLE entity_relationship
        ADD COLUMN IF NOT EXISTS pipelineLineageId VARCHAR(36)
          CHARACTER SET utf8mb4 COLLATE utf8mb4_bin GENERATED ALWAYS AS
            (CAST(JSON_UNQUOTE(JSON_EXTRACT(json, '$.pipeline.id')) AS CHAR(36))) VIRTUAL,
        ADD INDEX IF NOT EXISTS idx_entity_relationship_pipeline_relation (pipelineLineageId, relation)
      """;
    } else if (CHART_METRICS_MIGRATION.matcher(sql).find()) {
      return """
      UPDATE di_chart_entity
      SET json = JSON_SET(
        JSON_REMOVE(json, '$.chartDetails.formula', '$.chartDetails.filter',
                    '$.chartDetails.function', '$.chartDetails.field', '$.chartDetails.treeFilter'),
        '$.chartDetails.metrics',
        JSON_ARRAY(JSON_EXTRACT((
          SELECT JSON_OBJECTAGG(metric, JSON_UNQUOTE(JSON_EXTRACT(
            di_chart_entity.json, CONCAT('$.chartDetails.', metric))))
          FROM JSON_TABLE('["formula","filter","function","field","treeFilter"]', '$[*]'
            COLUMNS (metric VARCHAR(20) PATH '$')) AS metric_keys
          WHERE JSON_EXTRACT(di_chart_entity.json, CONCAT('$.chartDetails.', metric)) IS NOT NULL
        ), '$')))
      WHERE JSON_EXTRACT(json, '$.chartDetails.metrics') IS NULL
      """;
    } else {
      String result = TABLE_DDL.matcher(sql).find() ? rewriteTableDdl(sql) : sql;
      if (MYSQL_COLLATION.matcher(result).find()
          && !MYSQL_DEFAULT_COLLATION.equals(collation)
          && UTF8MB4_COLLATION.matcher(collation).matches()) {
        result = alignCollations(result, collation);
      }

      if (COMMON_TABLE_EXPRESSION.matcher(result).find()) {
        result = rewriteDeleteWithCte(result);
      }

      if (CHANGE_EVENT.matcher(result).find() && OFFSET.matcher(result).find()) {
        result = quoteChangeEventOffset(result);
      }

      if (!MYSQL_SYNTAX.matcher(result).find() && !JSON_BOOLEAN_COMPARISON.matcher(result).find()) {
        return result;
      } else {
        Replacement replacement;
        while ((replacement = findRewrite(result, tokenize(result))) != null) {
          result = replacement.apply(result);
        }

        return result;
      }
    }
  }

  private static String alignCollations(String sql, String collation) {
    List<Token> tokens = tokenize(sql);

    for (int i = tokens.size() - 1; i > 0; i--) {
      Token token = tokens.get(i);
      if (token.is("utf8mb4_0900_ai_ci")
          && (tokens.get(i - 1).is("COLLATE")
              || i > 1 && tokens.get(i - 1).is("=") && tokens.get(i - 2).is("COLLATE"))) {
        sql = new Replacement(token.start(), token.end(), collation).apply(sql);
      }
    }

    return sql;
  }

  private static String quoteChangeEventOffset(String sql) {
    List<Token> tokens = tokenize(sql);
    if (tokens.stream().noneMatch(item -> item.identifier().equals("change_event"))) {
      return sql;
    } else {
      for (int i = tokens.size() - 1; i > 0; i--) {
        Token token = tokens.get(i);
        if (token.is("offset") && !tokens.get(i - 1).is(":")) {
          if (i + 1 < tokens.size()) {
            Token next = tokens.get(i + 1);
            if (next.is(":") || next.is("?") || Character.isDigit(next.text().charAt(0))) {
              continue;
            }
          }

          sql = new Replacement(token.start(), token.end(), "`" + token.text() + "`").apply(sql);
        }
      }

      return sql;
    }
  }

  private static String rewriteDeleteWithCte(String sql) {
    List<Token> tokens = tokenize(sql);
    if (tokens.size() >= 7
        && tokens.getFirst().is("WITH")
        && tokens.get(1).isIdentifier()
        && tokens.get(2).is("AS")
        && tokens.get(3).is("(")) {
      int end = matchParenthesis(tokens, 3, 1);
      if (end >= 0 && end + 1 < tokens.size() && tokens.get(end + 1).is("DELETE")) {
        Token alias = tokens.get(1);
        String subquery = sql.substring(tokens.get(3).start(), tokens.get(end).end());
        boolean replaced = false;

        for (int i = tokens.size() - 1; i > end + 1; i--) {
          Token token = tokens.get(i);
          if (tokens.get(i - 1).is("FROM") && token.is(alias.text())) {
            sql =
                new Replacement(token.start(), token.end(), subquery + " AS " + alias.text())
                    .apply(sql);
            replaced = true;
          }
        }

        return replaced
            ? sql.substring(0, tokens.getFirst().start())
                + sql.substring(tokens.get(end + 1).start())
            : sql;
      } else {
        return sql;
      }
    } else {
      return sql;
    }
  }

  private static String rewriteTableDdl(String sql) {
    List<Token> tokens = tokenize(sql);
    if (tokens.size() >= 3 && tokens.getFirst().is("SET") && tokens.get(1).is("@")) {
      return rewritePreparedDdl(sql, tokens);
    } else if (tokens.size() >= 3
        && tokens.get(1).is("TABLE")
        && (tokens.getFirst().is("CREATE") || tokens.getFirst().is("ALTER"))) {
      List<Replacement> edits = new ArrayList<>();
      Set<String> generatedColumns = new HashSet<>();

      for (int i = 3; i + 3 < tokens.size(); i++) {
        if (tokens.get(i).is("GENERATED")
            && tokens.get(i + 1).is("ALWAYS")
            && tokens.get(i + 2).is("AS")
            && tokens.get(i + 3).is("(")) {
          rewriteGeneratedColumn(sql, tokens, i, generatedColumns, edits);
        }
      }

      if (tokens.getFirst().is("ALTER") && tokens.get(2).identifier().equals("tag")) {
        generatedColumns.add("id");
      }

      for (int keyIndex = 3; keyIndex + 3 < tokens.size(); keyIndex++) {
        if (tokens.get(keyIndex).is("PRIMARY")
            && tokens.get(keyIndex + 1).is("KEY")
            && tokens.get(keyIndex + 2).is("(")) {
          int end = matchParenthesis(tokens, keyIndex + 2, 1);

          for (int j = keyIndex + 3; j < end; j++) {
            if (generatedColumns.contains(tokens.get(j).identifier())) {
              edits.add(
                  new Replacement(
                      tokens.get(keyIndex).start(), tokens.get(keyIndex + 1).end(), "UNIQUE KEY"));
              break;
            }
          }
        }
      }

      edits.sort(Comparator.comparingInt(Replacement::start).reversed());

      for (Replacement edit : edits) {
        sql = edit.apply(sql);
      }

      return sql;
    } else {
      return sql;
    }
  }

  private static String rewritePreparedDdl(String sql, List<Token> tokens) {
    for (int i = tokens.size() - 1; i >= 3; i--) {
      Token token = tokens.get(i);
      if (token.text().startsWith("'") && TABLE_DDL.matcher(token.text()).find()) {
        String ddl = token.text().substring(1, token.text().length() - 1).replace("''", "'");
        String rewritten = rewriteTableDdl(ddl);
        if (!rewritten.equals(ddl)) {
          sql =
              new Replacement(token.start(), token.end(), "'" + rewritten.replace("'", "''") + "'")
                  .apply(sql);
        }
      }
    }

    return sql;
  }

  private static void rewriteGeneratedColumn(
      String sql,
      List<Token> tokens,
      int index,
      Set<String> generatedColumns,
      List<Replacement> edits) {
    int open = index + 3;
    int close = matchParenthesis(tokens, open, 1);
    int start = generatedColumnStart(tokens, index);
    if (close >= 0 && start + 1 < index) {
      Token column = tokens.get(start);
      generatedColumns.add(column.identifier());
      if (tokens.get(open + 1).is("FROM_UNIXTIME")
          && open + 3 < close
          && tokens.get(open + 2).is("(")
          && matchParenthesis(tokens, open + 2, 1) == close - 1) {
        String argument = sql.substring(tokens.get(open + 2).end(), tokens.get(close - 1).start());
        edits.add(
            new Replacement(
                tokens.get(open).end(),
                tokens.get(close).start(),
                "TIMESTAMPADD(SECOND, " + argument + ", TIMESTAMP '1970-01-01 00:00:00')"));
      } else if (isBooleanColumn(tokens, start, index)) {
        String expression = sql.substring(tokens.get(open).end(), tokens.get(close).start());
        if (expression.contains("->")
            || expression.toUpperCase(Locale.ROOT).contains("JSON_EXTRACT")) {
          String rewritten =
              UNSIGNED_JSON_BOOLEAN_CAST
                  .matcher(expression)
                  .replaceAll(match -> Matcher.quoteReplacement(jsonBooleanValue(match.group(1))));
          edits.add(
              new Replacement(
                  tokens.get(open).end(), tokens.get(close).start(), jsonBooleanValue(rewritten)));
        }
      }

      int after = close + 1;
      if (after < tokens.size()
          && (tokens.get(after).is("VIRTUAL")
              || tokens.get(after).is("STORED")
              || tokens.get(after).is("PERSISTENT"))) {
        after++;
      }

      if (after + 1 < tokens.size()
          && tokens.get(after).is("NOT")
          && tokens.get(after + 1).is("NULL")) {
        edits.add(
            new Replacement(
                tokens.get(after).start(),
                tokens.get(after + 1).end(),
                "CHECK (" + column.text() + " IS NOT NULL)"));
      } else if (after < tokens.size() && tokens.get(after).is("NULL")) {
        edits.add(new Replacement(tokens.get(after).start(), tokens.get(after).end(), ""));
      }
    }
  }

  private static String jsonBooleanValue(String expression) {
    String unquoted = "JSON_UNQUOTE(" + expression + ")";
    return "CASE "
        + unquoted
        + " WHEN 'true' THEN 1 WHEN 'false' THEN 0 ELSE CAST(NULLIF("
        + unquoted
        + ", 'null') AS SIGNED) END";
  }

  private static boolean isBooleanColumn(List<Token> tokens, int start, int end) {
    Token type = tokens.get(start + 1);
    return type.is("BOOLEAN")
        || type.is("BOOL")
        || type.is("TINYINT")
            && start + 4 < end
            && tokens.get(start + 2).is("(")
            && tokens.get(start + 3).is("1")
            && tokens.get(start + 4).is(")");
  }

  private static int generatedColumnStart(List<Token> tokens, int index) {
    for (int i = index - 1; i >= 0; i--) {
      Token token = tokens.get(i);
      if (token.is(")")) {
        i = matchParenthesis(tokens, i, -1);
      } else if (token.is("(")
          || token.is(",")
          || token.is("COLUMN")
          || token.is("MODIFY")
          || token.is("ADD")) {
        return i + 1;
      }
    }

    return index;
  }

  private static List<Token> tokenize(String sql) {
    ArrayList<Token> tokens = new ArrayList<>();
    Matcher matcher = TOKENS.matcher(sql);

    while (matcher.find()) {
      String text = matcher.group();
      if (!text.startsWith("--") && !text.startsWith("#") && !text.startsWith("/*")) {
        tokens.add(new Token(text, matcher.start(), matcher.end()));
      }
    }

    return tokens;
  }

  private static Replacement findRewrite(String sql, List<Token> tokens) {
    for (int i = 0; i < tokens.size(); i++) {
      Token token = tokens.get(i);
      String keyword = token.text().toUpperCase(Locale.ROOT);

      Replacement replacement =
          switch (keyword) {
            case "CAST" -> rewriteCast(sql, tokens, i);
            case "JSON_EXTRACT" -> rewriteJsonBooleanPredicate(sql, tokens, i);
            case "JSON_VALUE" -> rewriteJsonValue(sql, tokens, i);
            case "REGEXP_LIKE" -> rewriteRegexpLike(sql, tokens, i);
            case "->", "->>" -> rewriteArrow(sql, tokens, i);
            default -> null;
          };
      if (replacement != null) {
        return replacement;
      }
    }

    return null;
  }

  private static Replacement rewriteJsonBooleanPredicate(
      String sql, List<Token> tokens, int index) {
    int open = index + 1;
    if (open < tokens.size() && tokens.get(open).is("(")) {
      int close = matchParenthesis(tokens, open, 1);
      if (close >= 0 && close + 2 < tokens.size()) {
        Token operator = tokens.get(close + 1);
        Token literal = tokens.get(close + 2);
        if ((operator.is("=") || operator.is("<>") || operator.is("!="))
            && (literal.is("TRUE") || literal.is("FALSE"))) {
          int start = tokens.get(index).start();
          String expression = sql.substring(start, tokens.get(close).end());
          String values = literal.is("TRUE") ? "('true', '1')" : "('false', '0')";
          String comparison = operator.is("=") ? " IN " : " NOT IN ";
          return new Replacement(
              start, literal.end(), "JSON_UNQUOTE(" + expression + ")" + comparison + values);
        } else {
          return null;
        }
      } else {
        return null;
      }
    } else {
      return null;
    }
  }

  private static Replacement rewriteJsonValue(String sql, List<Token> tokens, int index) {
    int open = index + 1;
    if (open < tokens.size() && tokens.get(open).is("(")) {
      int close = matchParenthesis(tokens, open, 1);
      if (close >= open + 5
          && tokens.get(close - 2).is("RETURNING")
          && tokens.get(close - 1).is("CHAR")) {
        int start = tokens.get(index).start();
        String expression = sql.substring(start, tokens.get(close - 2).start()).stripTrailing();
        return new Replacement(start, tokens.get(close).end(), "CAST(" + expression + ") AS CHAR)");
      } else {
        return null;
      }
    } else {
      return null;
    }
  }

  private static Replacement rewriteRegexpLike(String sql, List<Token> tokens, int index) {
    int open = index + 1;
    if (open < tokens.size() && tokens.get(open).is("(")) {
      int close = matchParenthesis(tokens, open, 1);
      if (close >= open + 6 && tokens.get(close - 2).is(",") && tokens.get(close - 1).is("'i'")) {
        for (int i = open + 1; i < close - 2; i++) {
          if (tokens.get(i).is("(")) {
            i = matchParenthesis(tokens, i, 1);
          } else if (tokens.get(i).is(",")) {
            Token separator = tokens.get(i);
            String expression = sql.substring(tokens.get(open).end(), separator.start()).strip();
            String pattern = sql.substring(separator.end(), tokens.get(close - 2).start()).strip();
            return new Replacement(
                tokens.get(index).start(),
                tokens.get(close).end(),
                "(" + expression + " REGEXP CONCAT('(?i)', " + pattern + "))");
          }
        }

        return null;
      } else {
        return null;
      }
    } else {
      return null;
    }
  }

  private static Replacement rewriteCast(String sql, List<Token> tokens, int index) {
    int open = index + 1;
    if (open < tokens.size() && tokens.get(open).is("(")) {
      int close = matchParenthesis(tokens, open, 1);
      if (close >= open + 4 && tokens.get(close - 2).is("AS") && tokens.get(close - 1).is("JSON")) {
        String expression =
            sql.substring(tokens.get(open).end(), tokens.get(close - 2).start()).strip();
        Replacement comparison = rewriteComparison(sql, tokens, index, close, expression);
        return comparison != null
            ? comparison
            : new Replacement(
                tokens.get(index).start(), tokens.get(close).end(), extract(expression, "'$'"));
      } else {
        return null;
      }
    } else {
      return null;
    }
  }

  private static Replacement rewriteComparison(
      String sql, List<Token> tokens, int start, int end, String expression) {
    int operatorIndex = start - 1;
    if (operatorIndex >= 1
        && predicate(tokens, operatorIndex)
        && tokens.get(operatorIndex - 1).isIdentifier()) {
      String operator = tokens.get(operatorIndex).text();
      if (!Set.of("=", "<>", "!=").contains(operator)) {
        return null;
      } else {
        int leftStart = identifierStart(tokens, operatorIndex - 1);
        String left =
            sql.substring(tokens.get(leftStart).start(), tokens.get(operatorIndex - 1).end());
        String condition =
            (operator.equals("=") ? "" : "NOT ") + "JSON_EQUALS(" + left + ", " + expression + ")";
        return new Replacement(tokens.get(leftStart).start(), tokens.get(end).end(), condition);
      }
    } else {
      return null;
    }
  }

  private static boolean predicate(List<Token> tokens, int index) {
    for (int i = index - 1; i >= 0; i--) {
      String keyword = tokens.get(i).text().toUpperCase(Locale.ROOT);
      if (keyword.equals(")")) {
        i = matchParenthesis(tokens, i, -1);
      } else if (PREDICATE_CLAUSES.contains(keyword) || ASSIGNMENT_CLAUSES.contains(keyword)) {
        return PREDICATE_CLAUSES.contains(keyword);
      }
    }

    return false;
  }

  private static Replacement rewriteArrow(String sql, List<Token> tokens, int index) {
    if (index != 0 && index + 1 < tokens.size()) {
      Token path = tokens.get(index + 1);
      int first = expressionStart(tokens, index - 1);
      if (first >= 0 && path.text().startsWith("'")) {
        int start = tokens.get(first).start();
        Token previous = tokens.get(index - 1);
        if (tokens.get(index).is("->>")
            && path.text().equals("'$.pipeline.id'")
            && previous.identifier().equals("json")
            && tokens.getFirst().is("SELECT")
            && ENTITY_RELATIONSHIP.matcher(sql).find()) {
          String prefix = sql.substring(start, previous.start());
          return new Replacement(start, path.end(), prefix + PIPELINE_LINEAGE_COLUMN);
        } else {
          String operand = sql.substring(start, tokens.get(index - 1).end());
          String extraction = extract(operand, path.text());
          String result =
              tokens.get(index).is("->>") ? "JSON_UNQUOTE(" + extraction + ")" : extraction;
          return new Replacement(start, path.end(), result);
        }
      } else {
        return null;
      }
    } else {
      return null;
    }
  }

  private static int expressionStart(List<Token> tokens, int index) {
    if (tokens.get(index).isIdentifier()) {
      return identifierStart(tokens, index);
    } else if (!tokens.get(index).is(")")) {
      return -1;
    } else {
      int open = matchParenthesis(tokens, index, -1);
      if (open <= 0) {
        return open;
      } else {
        Token previous = tokens.get(open - 1);
        return previous.isIdentifier()
                && !NON_FUNCTIONS.contains(previous.text().toUpperCase(Locale.ROOT))
            ? identifierStart(tokens, open - 1)
            : open;
      }
    }
  }

  private static int identifierStart(List<Token> tokens, int index) {
    int start = index;

    while (start >= 2 && tokens.get(start - 1).is(".") && tokens.get(start - 2).isIdentifier()) {
      start -= 2;
    }

    return start;
  }

  private static int matchParenthesis(List<Token> tokens, int index, int direction) {
    String open = direction > 0 ? "(" : ")";
    String close = direction > 0 ? ")" : "(";
    int depth = 1;

    for (int i = index + direction; i >= 0 && i < tokens.size(); i += direction) {
      if (tokens.get(i).is(open)) {
        depth++;
      } else if (tokens.get(i).is(close)) {
        if (--depth == 0) {
          return i;
        }
      }
    }

    return -1;
  }

  private static String extract(String expression, String path) {
    return "JSON_EXTRACT(" + expression + ", " + path + ")";
  }

  private record Replacement(int start, int end, String text) {
    private String apply(String sql) {
      return sql.substring(0, this.start) + this.text + sql.substring(this.end);
    }
  }

  private record Token(String text, int start, int end) {
    private String identifier() {
      String lower = this.text.toLowerCase(Locale.ROOT);
      return lower.startsWith("`") && lower.length() > 1
          ? lower.substring(1, lower.length() - 1)
          : lower;
    }

    private boolean is(String value) {
      return this.text.equalsIgnoreCase(value);
    }

    private boolean isIdentifier() {
      char first = this.text.charAt(0);
      return first == '`' || first == '_' || Character.isLetter(first);
    }
  }
}
