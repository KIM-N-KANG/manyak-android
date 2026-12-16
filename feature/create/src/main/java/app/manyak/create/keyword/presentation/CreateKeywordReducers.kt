package app.manyak.create.keyword.presentation

import app.manyak.create.entity.StoryTagCategory

internal fun reduceKeywordState(
    state: CreateKeywordUiState,
    event: CreateKeywordEvent,
): CreateKeywordUiState =
    when (event) {
        is CreateKeywordEvent.SnapshotRestored -> event.snapshot.toKeywordUiState(state).reconcileGenres()

        CreateKeywordEvent.RestoreFinished -> state.copy(isRestoring = false)

        is CreateKeywordEvent.ContentRejected ->
            event.snapshot
                .toKeywordUiState(state)
                .copy(contentRejected = true)
                .reconcileGenres()

        is CreateKeywordEvent.ExitWarningChanged -> state.copy(exitWarning = event.warning)

        is CreateKeywordEvent.EntryFailedChanged -> state.copy(entryFailed = event.failed)

        else -> reduceKeywordContent(state, event)
    }

private fun reduceKeywordContent(
    state: CreateKeywordUiState,
    event: CreateKeywordEvent,
): CreateKeywordUiState =
    when (event) {
        is CreateKeywordEvent.TagsLoaded -> state.copy(providedTags = ProvidedTags.Loaded(event.byCategory))
        CreateKeywordEvent.TagsLoadFailed -> state.copy(providedTags = ProvidedTags.Failed)
        CreateKeywordEvent.TagsReloadStarted -> state.copy(providedTags = ProvidedTags.Loading)
        is CreateKeywordEvent.CategoryChanged ->
            state.copy(
                activeCategory = event.category,
                genrePicker = state.genrePicker.copy(expanded = false),
            )
        is CreateKeywordEvent.ValidationFailed -> state.copy(validationErrorCategory = event.category)
        CreateKeywordEvent.GenerateAttempted -> state.copy(hasAttemptedGenerate = true)
        CreateKeywordEvent.StorylineGenerationStarted ->
            state.copy(isGeneratingStorylines = true, contentRejected = false)
        else -> reduceKeywordInput(state, event)
    }

private fun reduceKeywordInput(
    state: CreateKeywordUiState,
    event: CreateKeywordEvent,
): CreateKeywordUiState =
    when (event) {
        is CreateKeywordEvent.ProvidedTagToggled ->
            state
                .updateTarget(event.target) { character ->
                    character.copy(selectedTagIds = character.selectedTagIds.toggle(event.tagId))
                }.let {
                    if (event.target == KeywordTarget.Genre) {
                        it.copy(selectedGenreTagIds = it.selectedGenreTagIds.toggle(event.tagId))
                    } else {
                        it
                    }
                }.clearValidationErrorIfComplete(event.target.category)

        is CreateKeywordEvent.CustomTagToggled ->
            state
                .updateCustomTags(event.target) { tags ->
                    tags.mapIndexed { index, tag ->
                        if (index == event.index) tag.copy(selected = !tag.selected) else tag
                    }
                }.clearValidationErrorIfComplete(event.target.category)

        is CreateKeywordEvent.CustomTagAdded ->
            state
                .updateCustomTags(event.target) { tags -> tags + CustomTag(name = event.name, selected = true) }
                .clearValidationErrorIfComplete(event.target.category)

        is CreateKeywordEvent.CharacterNameChanged ->
            state.updateTarget(event.target) { it.copy(name = event.name) }

        is CreateKeywordEvent.CharacterGenderChanged ->
            state.updateTarget(event.target) { it.copy(gender = event.gender) }

        CreateKeywordEvent.SupportingCharacterAdded ->
            state.copy(
                supportingCharacters = state.supportingCharacters + KeywordCharacter(id = state.nextSupportingId),
                nextSupportingId = state.nextSupportingId + 1,
            )

        is CreateKeywordEvent.SupportingCharacterToggled ->
            state.copy(collapsedCharacterIds = state.collapsedCharacterIds.toggle(event.characterId))

        is CreateKeywordEvent.RemoveCharacterRequested -> state.copy(pendingRemoveCharacterId = event.characterId)

        is CreateKeywordEvent.SupportingCharacterRemoved ->
            state.copy(
                supportingCharacters = state.supportingCharacters.filterNot { it.id == event.characterId },
                collapsedCharacterIds = state.collapsedCharacterIds - event.characterId,
                pendingRemoveCharacterId = null,
            )

        else -> reduceGenrePicker(state, event)
    }

private fun Set<Long>.toggle(id: Long): Set<Long> = if (id in this) this - id else this + id

private fun CreateKeywordUiState.updateTarget(
    target: KeywordTarget,
    transform: (KeywordCharacter) -> KeywordCharacter,
): CreateKeywordUiState =
    when (target) {
        KeywordTarget.Genre -> this
        KeywordTarget.Protagonist -> copy(protagonist = transform(protagonist))
        is KeywordTarget.Supporting ->
            copy(
                supportingCharacters =
                    supportingCharacters.map { if (it.id == target.characterId) transform(it) else it },
            )
    }

private fun CreateKeywordUiState.updateCustomTags(
    target: KeywordTarget,
    transform: (List<CustomTag>) -> List<CustomTag>,
): CreateKeywordUiState =
    when (target) {
        KeywordTarget.Genre -> this
        else -> updateTarget(target) { it.copy(customTags = transform(it.customTags)) }
    }

private fun CreateKeywordUiState.clearValidationErrorIfComplete(category: StoryTagCategory): CreateKeywordUiState =
    if (validationErrorCategory == category && isComplete(category)) {
        copy(validationErrorCategory = null)
    } else {
        this
    }

internal fun CreateKeywordUiState.supportingCharacterEvent(intent: CreateKeywordIntent): CreateKeywordEvent? =
    when (intent) {
        CreateKeywordIntent.AddSupportingCharacter ->
            CreateKeywordEvent.SupportingCharacterAdded.takeIf {
                supportingCharacters.size < CreateKeywordUiState.SUPPORTING_CHARACTER_MAX
            }
        is CreateKeywordIntent.RemoveSupportingCharacter ->
            supportingCharacters.firstOrNull { it.id == intent.characterId }?.let { character ->
                if (character.hasInput) {
                    CreateKeywordEvent.RemoveCharacterRequested(character.id)
                } else {
                    CreateKeywordEvent.SupportingCharacterRemoved(character.id)
                }
            }
        is CreateKeywordIntent.ToggleSupportingCharacter ->
            CreateKeywordEvent.SupportingCharacterToggled(intent.characterId)
        CreateKeywordIntent.ConfirmRemoveSupportingCharacter ->
            pendingRemoveCharacterId?.let(CreateKeywordEvent::SupportingCharacterRemoved)
        CreateKeywordIntent.DismissRemoveSupportingCharacter -> CreateKeywordEvent.RemoveCharacterRequested(null)
        else -> null
    }
