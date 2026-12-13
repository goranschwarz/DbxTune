/*******************************************************************************
 * Copyright (C) 2010-2027 Goran Schwarz
 *
 * This file is part of DbxTune
 * DbxTune is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, version 3 of the License.
 ******************************************************************************/
package com.dbxtune.central.mcp;

import java.lang.invoke.MethodHandles;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.central.pcs.CentralPcsWriterHandler;
import com.dbxtune.central.pcs.CentralPersistReader;
import com.dbxtune.central.pcs.CentralPersistWriterJdbc;
import com.dbxtune.central.pcs.objects.DbxCentralUser;
import com.dbxtune.central.pcs.objects.DbxCentralUser.UserStatus;
import com.dbxtune.utils.Configuration;

/**
 * The per-user MCP access tokens, handed out by the OAuth login ({@code OAuthStubServlet}).
 * <p>
 * Only a SHA-256 hash of each token is kept, in the DbxCentral database table {@code DbxCentralMcpTokens}.
 * A token is valid while it has not expired and its user may still log in
 * (deleted, locked or not yet approved users: the token stops working at once).
 * <p>
 * The tokens are kept in memory and checked there, so MCP clients keep working while the database is busy
 * (for example the nightly H2 compaction). Changes are written to the database right away (new, revoked and
 * expired tokens) or at most once a minute ('last used'). A write that fails is tried again later.
 */
public class McpTokenStore
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	public  static final String TOKEN_PREFIX = "dbxmcp_";

	private static final long   USER_CHECK_CACHE_MS = 60_000;     // re-read the user's status at most once a minute
	private static final long   SAVE_LAST_USED_MS   = 60_000;     // write 'lastUsed' changes at most once a minute
	private static final long   PURGE_INTERVAL_MS   = 3_600_000;  // remove expired tokens at most once an hour
	private static final long   LOAD_RETRY_MS       = 30_000;     // database not ready at start: try to read the tokens again after this

	/** One token (as stored: the hash, never the token itself) */
	public static class Entry
	{
		public String hash;
		public String user;
		public String client;
		public long   created;
		public long   expires;
		public long   lastUsed;
		public String lastUsedIp;
	}

	private static final McpTokenStore _instance = new McpTokenStore();
	public static McpTokenStore getInstance() { return _instance; }

	private final SecureRandom             _random   = new SecureRandom();
	private final Map<String, Entry>       _byHash   = new ConcurrentHashMap<>();
	private final Map<String, long[]>      _userOk   = new ConcurrentHashMap<>(); // user -> [checkedAt, ok?1:0]
	private final Set<String>              _toSave   = new LinkedHashSet<>();     // hashes to insert/update in the database
	private final Set<String>              _toDelete = new LinkedHashSet<>();     // hashes to delete from the database
	private boolean _loaded;
	private long    _lastLoadTry;
	private long    _lastSave;
	private long    _lastPurge;

	private McpTokenStore()
	{
	}

	//-------------------------------------------------------------------------
	// Public API
	//-------------------------------------------------------------------------

	/** How long a new token is valid (days), see {@link McpController#PROPKEY_oauthTokenDays} */
	public static int getTokenDays()
	{
		int days = Configuration.getCombinedConfiguration().getIntProperty(McpController.PROPKEY_oauthTokenDays, McpController.DEFAULT_oauthTokenDays);
		return Math.max(1, days);
	}

	/**
	 * Create a token for a user. Returns the token (the only time it exists in clear text).
	 */
	public synchronized String issue(String user, String client)
	{
		load();

		byte[] bytes = new byte[32];
		_random.nextBytes(bytes);
		String token = TOKEN_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

		long now = System.currentTimeMillis();
		Entry e = new Entry();
		e.hash    = hash(token);
		e.user    = user;
		e.client  = client;
		e.created = now;
		e.expires = now + getTokenDays() * 24L * 3600L * 1000L;

		_byHash.put(e.hash, e);
		_toSave.add(e.hash);
		save(true);

		_logger.info("MCP: issued a token for user '{}', client '{}', valid {} days.", user, client, getTokenDays());
		return token;
	}

	/**
	 * Check a token from an 'Authorization: Bearer' header.
	 * @return the token (user, client...), or null when the token is unknown, expired or its user may not log in
	 */
	public synchronized Entry validate(String token, String clientIp)
	{
		if (token == null || !token.startsWith(TOKEN_PREFIX))
			return null;

		load();
		purgeExpired(false);

		Entry e = _byHash.get(hash(token));
		long now = System.currentTimeMillis();
		if (e == null || e.expires < now)
			return null;

		if (!isUserAllowed(e.user))
			return null;

		if (now - e.lastUsed > SAVE_LAST_USED_MS || clientIp != null && !clientIp.equals(e.lastUsedIp))
		{
			e.lastUsed   = now;
			e.lastUsedIp = clientIp;
			_toSave.add(e.hash);
		}
		save(false);

		return e;
	}

	/** All tokens (not expired) of one user, or of all users when user is null */
	public synchronized List<Entry> list(String user)
	{
		load();
		purgeExpired(false);

		List<Entry> list = new ArrayList<>();
		for (Entry e : _byHash.values())
			if (user == null || user.equals(e.user))
				list.add(e);
		list.sort((a, b) -> Long.compare(b.lastUsed, a.lastUsed));
		return list;
	}

	/** Remove all tokens of a user. Returns how many were removed. */
	public synchronized int revokeUser(String user)
	{
		load();
		int removed = remove(e -> e.user != null && e.user.equals(user));
		_userOk.remove(user);
		if (removed > 0)
		{
			save(true);
			_logger.info("MCP: revoked {} token(s) of user '{}'.", removed, user);
		}
		return removed;
	}

	//-------------------------------------------------------------------------
	// Helpers
	//-------------------------------------------------------------------------

	/** The user exists and may log in (cached a minute). The built-in 'admin' may exist without a row. */
	private boolean isUserAllowed(String user)
	{
		long now = System.currentTimeMillis();
		long[] cached = _userOk.get(user);
		if (cached != null && now - cached[0] < USER_CHECK_CACHE_MS)
			return cached[1] == 1;

		boolean ok;
		try
		{
			DbxCentralUser u = CentralPersistReader.hasInstance() ? CentralPersistReader.getInstance().getDbxCentralUser(user) : null;
			if (u == null)
				ok = "admin".equals(user);
			else
				ok = UserStatus.isLoginAllowed(u.getStatus());
		}
		catch (Exception ex)
		{
			// Can't read the user (database busy?): keep the last answer, else allow (the token itself is valid)
			_logger.warn("MCP: could not check user '{}': {}", user, ex.toString());
			ok = cached == null || cached[1] == 1;
		}
		_userOk.put(user, new long[] { now, ok ? 1 : 0 });
		return ok;
	}

	private void purgeExpired(boolean force)
	{
		long now = System.currentTimeMillis();
		if (!force && now - _lastPurge < PURGE_INTERVAL_MS)
			return;
		_lastPurge = now;

		int removed = remove(e -> e.expires < now);
		if (removed > 0)
		{
			_logger.info("MCP: removed {} expired token(s).", removed);
			save(true);
		}
	}

	/** Remove tokens from memory, and remember to delete them in the database */
	private int remove(Predicate<Entry> filter)
	{
		int removed = 0;
		for (Entry e : new ArrayList<>(_byHash.values()))
		{
			if (filter.test(e))
			{
				_byHash.remove(e.hash);
				_toSave.remove(e.hash);
				_toDelete.add(e.hash);
				removed++;
			}
		}
		return removed;
	}

	/** Read the tokens from the database (once; if the database isn't ready yet, try again a bit later) */
	private void load()
	{
		if (_loaded)
			return;

		long now = System.currentTimeMillis();
		if (now - _lastLoadTry < LOAD_RETRY_MS)
			return;
		_lastLoadTry = now;

		if ( ! CentralPersistReader.hasInstance() )
			return;
		try
		{
			int count = 0;
			for (Entry e : CentralPersistReader.getInstance().getMcpTokens())
			{
				// A token issued before the read (database not ready at start) is already in memory: keep that one
				if (e.hash != null && e.user != null && _byHash.putIfAbsent(e.hash, e) == null)
					count++;
			}
			_loaded = true;
			_logger.info("MCP: read {} token(s) from the database.", count);
			purgeExpired(true);
		}
		catch (Exception ex)
		{
			_logger.warn("MCP: could not read the tokens from the database, trying again in {} seconds. Caught: {}", LOAD_RETRY_MS / 1000, ex.toString());
		}
	}

	/**
	 * Write the changes to the database.
	 * @param now  true: write now (new/removed tokens), false: only if the last write was more than a minute ago ('last used')
	 */
	private void save(boolean now)
	{
		if (_toSave.isEmpty() && _toDelete.isEmpty())
			return;
		long time = System.currentTimeMillis();
		if (!now && time - _lastSave < SAVE_LAST_USED_MS)
			return;
		_lastSave = time;

		CentralPersistWriterJdbc writer = CentralPcsWriterHandler.hasInstance() ? CentralPcsWriterHandler.getInstance().getJdbcWriter() : null;
		if (writer == null)
			return;
		try
		{
			for (String hash : new ArrayList<>(_toDelete))
			{
				writer.deleteMcpToken(hash);
				_toDelete.remove(hash);
			}
			for (String hash : new ArrayList<>(_toSave))
			{
				Entry e = _byHash.get(hash);
				if (e != null)
					writer.saveMcpToken(e.hash, e.user, e.client, e.created, e.expires, e.lastUsed, e.lastUsedIp);
				_toSave.remove(hash);
			}
		}
		catch (Exception ex)
		{
			// Database busy (the nightly compaction?) or gone: the tokens still work from memory, write them later
			_logger.warn("MCP: could not write {} token change(s) to the database, trying again in a minute. Caught: {}", _toSave.size() + _toDelete.size(), ex.toString());
		}
	}

	private static String hash(String token)
	{
		try
		{
			byte[] h = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
			return Base64.getUrlEncoder().withoutPadding().encodeToString(h);
		}
		catch (NoSuchAlgorithmException ex)
		{
			throw new IllegalStateException("SHA-256 not available", ex);
		}
	}
}
