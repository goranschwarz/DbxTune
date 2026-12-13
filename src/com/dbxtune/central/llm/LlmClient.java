/*******************************************************************************
 * Copyright (C) 2010-2027 Goran Schwarz
 *
 * This file is part of DbxTune
 * DbxTune is a family of sub-products *Tune, hence the Dbx
 * Here are some of the tools: AseTune, IqTune, RsTune, RaxTune, HanaTune,
 *          SqlServerTune, PostgresTune, MySqlTune, MariaDbTune, Db2Tune, ...
 *
 * DbxTune is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, version 3 of the License.
 *
 * DbxTune is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with DbxTune.  If not, see <http://www.gnu.org/licenses/>.
 ******************************************************************************/
package com.dbxtune.central.llm;

import java.util.List;

/**
 * A single LLM backend (Claude, OpenAI, Gemini, Ollama, ...) that can turn a
 * SQL statement plus its DDL/stats/plan context into an optimization suggestion.
 * <p>
 * Implementations are registered in {@link LlmClientRegistry}.
 */
public interface LlmClient
{
	/** Short, stable id used in config properties and API requests, e.g. {@code "claude"}. */
	String getProviderId();

	/** Human readable name, e.g. {@code "Claude (Anthropic)"}. */
	String getDisplayName();

	/** True if this provider is fully configured (API key / URL present) and can be used. */
	boolean isEnabled();

	/** The model id of {@link #getDefaultModelEntry()}, e.g. {@code "claude-opus-5-5"}. */
	String getModel();

	/** The models this provider offers in the dropdown, in configured order. */
	List<LlmModelEntry> getModels();

	/** The provider's default entry: the one named by {@code DbxCentral.llm.model.default} if this provider has it, else the first. */
	LlmModelEntry getDefaultModelEntry();

	/** The entry with this name, the default entry when the name is blank, or null when no such entry is configured. */
	LlmModelEntry getModelEntry(String name);

	/**
	 * Call the LLM with the given model entry and return its optimization suggestion.
	 * @param progress  told what the model is doing while we wait (when the provider streams its answer); never null
	 */
	LlmOptimizeResponse optimize(LlmOptimizeRequest request, LlmModelEntry model, LlmProgress progress) throws Exception;

	/** What the model is doing while we wait for its answer: a phase ("thinking", "writing the answer") and an optional text. */
	interface LlmProgress
	{
		void update(String phase, String text);

		/** Paragraph 'index' (0, 1, ...) of the model's thinking summary: its complete sentences so far (it grows) */
		default void thinking(int index, String text) {}

		/** True when nobody waits for the answer any more (the user pressed Stop, the browser went away): the call is then cancelled */
		default boolean isCancelled() { return false; }

		/** Nobody is listening */
		LlmProgress NONE = (phase, text) -> {};
	}

	/**
	 * Build the exact prompt text {@link #optimize} would send, without calling the LLM. Pure/no
	 * side effects - callers can use this to show "what we tried to send" even when {@link #optimize}
	 * itself fails (e.g. the provider's HTTP call failing after the prompt was already built).
	 */
	String buildPrompt(LlmOptimizeRequest request);
}
