package app.rhyvia.android.forum

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.rhyvia.android.core.auth.AuthSessionCoordinator
import app.rhyvia.android.core.auth.AuthState
import app.rhyvia.android.core.auth.StoredAuthSession
import app.rhyvia.android.core.database.ForumCacheStore
import app.rhyvia.android.core.model.ForumReplyDraft
import app.rhyvia.android.core.model.ForumSortOption
import app.rhyvia.android.core.model.ForumThreadDraft
import app.rhyvia.android.core.network.ForumRemoteDataSource
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ForumViewModel
    @Inject
    constructor(
        remote: ForumRemoteDataSource,
        cache: ForumCacheStore,
        private val authCoordinator: AuthSessionCoordinator,
    ) : ViewModel() {
        val controller = ForumController(remote = remote, cache = cache)
        val uiState: StateFlow<ForumUiState> = controller.state

        init {
            viewModelScope.launch {
                controller.loadCategories()
                controller.loadThreads(currentSession())
            }
            viewModelScope.launch {
                authCoordinator.state.collect { authState ->
                    controller.syncSession((authState as? AuthState.Authenticated)?.session)
                }
            }
        }

        fun refreshThreads() {
            viewModelScope.launch { controller.loadThreads(currentSession()) }
        }

        fun selectCategory(categoryId: String?) {
            viewModelScope.launch { controller.loadThreads(currentSession(), categoryId = categoryId) }
        }

        fun updateSearchQuery(query: String) {
            viewModelScope.launch { controller.loadThreads(currentSession(), searchQuery = query) }
        }

        fun selectSort(sort: ForumSortOption) {
            viewModelScope.launch { controller.loadThreads(currentSession(), sort = sort) }
        }

        fun loadMoreThreads() {
            viewModelScope.launch { controller.loadMoreThreads(currentSession()) }
        }

        fun openThread(
            threadId: String,
            targetPostId: String? = null,
        ) {
            viewModelScope.launch { controller.openThread(threadId, targetPostId, currentSession()) }
        }

        fun loadMorePosts() {
            viewModelScope.launch { controller.loadMorePosts(currentSession()) }
        }

        fun closeThreadDetail() {
            controller.closeThreadDetail()
        }

        fun clearTargetPostHighlight() {
            controller.clearTargetPostHighlight()
        }

        fun startThreadDraft(categoryId: String) {
            controller.startThreadDraft(categoryId)
        }

        fun updateThreadDraft(transform: (ForumThreadDraft) -> ForumThreadDraft) {
            controller.updateThreadDraft(transform)
        }

        fun submitThread() {
            viewModelScope.launch { controller.submitThread(currentSession()) }
        }

        fun updateReplyDraft(transform: (ForumReplyDraft) -> ForumReplyDraft) {
            controller.updateReplyDraft(transform)
        }

        fun submitReply() {
            viewModelScope.launch { controller.submitReply(currentSession()) }
        }

        private fun currentSession(): StoredAuthSession? =
            (authCoordinator.state.value as? AuthState.Authenticated)?.session
    }
