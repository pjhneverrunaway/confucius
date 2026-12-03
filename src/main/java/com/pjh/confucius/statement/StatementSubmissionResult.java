package com.pjh.confucius.statement;

import java.util.List;

/** statements is empty unless this submission was the second one (trial just moved to REVEALED). */
public record StatementSubmissionResult(boolean revealed, List<StatementView> statements) {
}
