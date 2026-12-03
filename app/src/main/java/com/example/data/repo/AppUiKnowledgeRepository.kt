package com.example.data.repo

import com.example.ai.CompactUiNode
import com.example.data.local.AppUiKnowledgeDao
import com.example.data.local.AppUiKnowledgeEntity

/**
 * Permanently remembers per-app UI patterns (search icon coordinates/viewId,
 * search bar location, list item layouts, primary buttons) across sessions
 * so repeated tasks execute locally with 0 cloud calls.
 */
class AppUiKnowledgeRepository(
    private val dao: AppUiKnowledgeDao
) {
    companion object {
        const val FEATURE_SEARCH_ICON = "search_icon"
        const val FEATURE_SEARCH_BAR = "search_bar"
        const val FEATURE_FIRST_RESULT = "first_result"
        const val FEATURE_SEND_BUTTON = "send_button"
        const val FEATURE_LIST_LAYOUT = "list_layout"
    }

    suspend fun getForApp(packageName: String): List<AppUiKnowledgeEntity> {
        if (packageName.isBlank() || packageName == "unknown") return emptyList()
        return dao.findForApp(packageName)
    }

    suspend fun findFeature(packageName: String, featureKey: String): AppUiKnowledgeEntity? {
        if (packageName.isBlank() || packageName == "unknown") return null
        return dao.findFeature(packageName, featureKey)
    }

    suspend fun recordNodeHit(
        packageName: String,
        featureKey: String,
        node: CompactUiNode,
        layoutHint: String = ""
    ) {
        recordCoordinateHit(
            packageName = packageName,
            featureKey = featureKey,
            targetLabel = node.label,
            viewId = node.viewId.orEmpty(),
            centerX = node.bounds.centerX(),
            centerY = node.bounds.centerY(),
            layoutHint = layoutHint.ifBlank { node.classShort }
        )
    }

    suspend fun recordCoordinateHit(
        packageName: String,
        featureKey: String,
        targetLabel: String,
        viewId: String = "",
        centerX: Int = 0,
        centerY: Int = 0,
        layoutHint: String = ""
    ) {
        if (packageName.isBlank() || packageName == "unknown" || packageName == "none") return
        val existing = dao.findFeature(packageName, featureKey)
        dao.upsert(
            AppUiKnowledgeEntity(
                id = existing?.id ?: 0L,
                packageName = packageName,
                featureKey = featureKey,
                targetLabel = targetLabel.take(80),
                viewId = viewId.take(80),
                centerX = centerX,
                centerY = centerY,
                layoutHint = layoutHint.take(120),
                hitCount = (existing?.hitCount ?: 0) + 1,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun getKnowledgeCount(): Int = dao.getAll().size

    suspend fun clearAll() = dao.clearAll()
}
