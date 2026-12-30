package io.github.hakunm.deepseekharness.data

internal data class ApprovalSubmission(
    val pending: List<PendingApproval>?,
    val accepted: Boolean,
)

/** A lost receipt is not proof of rejection. Reconcile by reading; never replay the POST. */
internal fun submitApproval(
    approvalId: String,
    decide: () -> Unit,
    readPending: () -> List<PendingApproval>,
): ApprovalSubmission {
    try {
        decide()
    } catch (failure: Exception) {
        if (failure !is java.io.IOException &&
            !(failure is DshApiException && failure.code == "APPROVAL_NOT_PENDING")) throw failure
        val pending = try { readPending() } catch (readFailure: Exception) {
            if (readFailure is kotlinx.coroutines.CancellationException) throw readFailure
            failure.addSuppressed(readFailure)
            throw failure
        }
        if (pending.any { it.id == approvalId }) throw failure
        return ApprovalSubmission(pending, accepted = false)
    }
    val pending = try { readPending() } catch (failure: Exception) {
        if (failure is kotlinx.coroutines.CancellationException) throw failure
        null // Receipt is confirmed; a subsequent refresh failure cannot undo the decision.
    }
    return ApprovalSubmission(pending, accepted = true)
}
