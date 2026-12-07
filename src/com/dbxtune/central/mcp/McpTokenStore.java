/*******************************************************************************
 * Copyright (C) 2010-2027 Goran Schwarz
 *
 * This file is part of DbxTune
 * DbxTune is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, version 3 of the License.
 ******************************************************************************/
package com.dbxtune.central.mcp;

import java.io.File;
import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.central.DbxTuneCentral;
import com.dbxtune.central.pcs.CentralPersistReader;
import com.dbxtune.central.pcs.objects.DbxCentralUser;
import com.dbxtune.central.pcs.objects.DbxCentralUser.UserStatus;
import com.dbxtune.utils.Configuration;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * The per-user MCP access tokens, handed out by the OAuth login ({@code OAuthStubServlet}).
 * <p>
 * Only a SHA-256 hash of each token is kept, in {@code <DBXTUNE_SAVE_DIR>/mcp-tokens.json}.
 * A token is valid while it has not expired and its user may still log in
 * (deleted, locked or not yet approved users: the token stops working at once).
 */
public class McpTokenStore
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	public  static final String TOKEN_PREFIX = "dbxmcp_";
	private static final String FILE_NAME    = "mcp-tokens.json";

	private static final long   USER_CHECK_CACHE_MS = 60_000;     // re-read the user's status at most once a minute
	private static final long   SAVE_LAST_USED_MS   = 60_000;     // write 'lastUsed' changes at most once a minute
	private static final long   PURGE_INTERVAL_MS   = 3_600_000;  // remove expired tokens at most once an hour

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
	private final ObjectMapper             _om       = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
	private final Map<String, Entry>       _byHash   = new ConcurrentHashMap<>();
	private final Map<String, long[]>      _userOk   = new ConcurrentHashMap<>(); // user -> [checkedAt, ok?1:0]
	private boolean _loaded;
	private boolean _dirty;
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
		save();

		_logger.info("MCP: issued a token for user '{}', client '{}', valid {} days.", user, client, getTokenDays());
		return token;
	}

	/**
	 * Check a token from an 'Authorization: Bearer' header.
	 * @return the user name, or null when the token is unknown, expired or its user may not log in
	 */
	public synchronized String validate(String token, String clientIp)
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
			_dirty = true;
		}
		if (_dirty && now - _lastSave > SAVE_LAST_USED_MS)
			save();

		return e.user;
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
		int before = _byHash.size();
		_byHash.values().removeIf(e -> e.user != null && e.user.equals(user));
		int removed = before - _byHash.size();
		_userOk.remove(user);
		if (removed > 0)
		{
			save();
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

		int before = _byHash.size();
		_byHash.values().removeIf(e -> e.expires < now);
		if (_byHash.size() != before)
		{
			_logger.info("MCP: removed {} expired token(s).", before - _byHash.size());
			save();
		}
	}

	private static File getFile()
	{
		return new File(DbxTuneCentral.getAppDataDir(), FILE_NAME);
	}

	private void load()
	{
		if (_loaded)
			return;
		_loaded = true;

		File f = getFile();
		if (!f.exists())
			return;
		try
		{
			List<Entry> list = _om.readValue(f, new TypeReference<List<Entry>>() {});
			for (Entry e : list)
				if (e.hash != null && e.user != null)
					_byHash.put(e.hash, e);
			_logger.info("MCP: read {} token(s) from '{}'.", _byHash.size(), f);
			purgeExpired(true);
		}
		catch (IOException ex)
		{
			_logger.error("MCP: could not read '" + f + "'. Users have to log in again from their MCP clients.", ex);
		}
	}

	private void save()
	{
		File f   = getFile();
		File tmp = new File(f.getPath() + ".tmp");
		try
		{
			_om.writeValue(tmp, new ArrayList<>(_byHash.values()));
			Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			_dirty    = false;
			_lastSave = System.currentTimeMillis();
		}
		catch (IOException ex)
		{
			_logger.error("MCP: could not write '" + f + "'.", ex);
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
