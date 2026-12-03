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
package com.dbxtune.cloud;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.invoke.MethodHandles;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.SocketException;
import java.net.SocketImpl;
import java.net.URI;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocketFactory;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.utils.StringUtil;
import com.google.api.client.http.HttpTransport;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.auth.http.HttpTransportFactory;

/**
 * Multi-address HTTPS client for Google Cloud REST APIs ({@link GcpLoggingClient}, {@link GcpMonitoringClient},
 * and {@link GcpCredentialsHelper}) that handles IPv6/IPv4 fallback without setting global
 * <code>-Djava.net.preferIPv4Stack=true</code>.
 * <p>
 * Java's built-in {@link java.net.http.HttpClient} and default {@link HttpsURLConnection} connect only to the single
 * {@link InetAddress} returned by {@link InetAddress#getByName(String)} with no Happy Eyeballs fallback. On IPv4-only
 * VMs / containers / VPCs where the OS still has IPv6 enabled on loopback/link-local, DNS for <code>*.googleapis.com</code>
 * can return an <code>AAAA</code> (IPv6) record first, causing TCP <code>connect()</code> to fail immediately with
 * <code>SocketException: Network is unreachable</code>.
 * <p>
 * This client resolves all candidate addresses via {@link InetAddress#getAllByName(String)}, falls back across all
 * returned addresses on connect failure, and remembers when IPv6 is unreachable (preferring IPv4 on subsequent GCP
 * connections while keeping IPv6 as a fallback).
 */
public class GcpHttpClient
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	/** Shared transport factory for {@link com.google.auth.oauth2.GoogleCredentials} token refresh calls. */
	private static final SSLSocketFactory     SHARED_SSL_SOCKET_FACTORY = new MultiAddressSSLSocketFactory(
		(SSLSocketFactory) SSLSocketFactory.getDefault(), InetAddress::getAllByName, SocketConnector.DEFAULT);
	private static final HttpTransport        SHARED_GOOGLE_TRANSPORT   = new NetHttpTransport.Builder()
		.setSslSocketFactory(SHARED_SSL_SOCKET_FACTORY)
		.build();
	private static final HttpTransportFactory GOOGLE_TRANSPORT_FACTORY  = () -> SHARED_GOOGLE_TRANSPORT;

	/** Bounded daemon pool for parallel fallback metric fetches in {@link GcpMonitoringClient}. */
	private static final ExecutorService ASYNC_POOL = Executors.newFixedThreadPool(8, r -> {
		Thread t = new Thread(r, "DbxTune-GcpHttpAsync");
		t.setDaemon(true);
		return t;
	});

	/** Pluggable DNS resolver (package-private for deterministic unit tests). */
	@FunctionalInterface
	interface AddressResolver
	{
		InetAddress[] resolve(String host) throws UnknownHostException;
	}

	/** Pluggable TCP socket connector (package-private for deterministic unit tests). */
	@FunctionalInterface
	interface SocketConnector
	{
		Socket connect(InetAddress addr, int port, int connectTimeoutMs, int soTimeoutMs) throws IOException;

		SocketConnector DEFAULT = (addr, port, connectTimeoutMs, soTimeoutMs) -> {
			Socket s = new Socket(Proxy.NO_PROXY);
			try
			{
				if (soTimeoutMs > 0)
					s.setSoTimeout(soTimeoutMs);
				s.connect(new InetSocketAddress(addr, port), Math.max(0, connectTimeoutMs));
				return s;
			}
			catch (IOException ex)
			{
				try { s.close(); } catch (IOException ignore) {}
				throw ex;
			}
		};
	}

	/** Optional request interceptor used by offline unit tests. */
	@FunctionalInterface
	interface RequestHandler
	{
		Response execute(String method, String url, String bearerToken, String jsonBody, Duration timeout) throws IOException;
	}

	public static final class Response
	{
		private final int    _statusCode;
		private final String _body;

		public Response(int statusCode, String body)
		{
			_statusCode = statusCode;
			_body       = body != null ? body : "";
		}

		public int    statusCode() { return _statusCode; }
		public String body()       { return _body; }
	}

	/**
	 * Flipped to <code>true</code> automatically the first time an IPv6 connect fails and IPv4 succeeds for a host,
	 * so subsequent GCP connections try IPv4 first without touching global JVM system properties.
	 */
	private static volatile boolean _preferIpv4 = false;

	private final int              _connectTimeoutMs;
	private final SSLSocketFactory _sslSocketFactory;
	private final RequestHandler   _testHandler;

	public GcpHttpClient(Duration connectTimeout)
	{
		this(connectTimeout, SHARED_SSL_SOCKET_FACTORY, null);
	}

	GcpHttpClient(Duration connectTimeout, SSLSocketFactory sslSocketFactory, RequestHandler testHandler)
	{
		_connectTimeoutMs = connectTimeout != null ? (int) Math.min(Integer.MAX_VALUE, Math.max(1000L, connectTimeout.toMillis())) : 10_000;
		_sslSocketFactory = sslSocketFactory != null ? sslSocketFactory : SHARED_SSL_SOCKET_FACTORY;
		_testHandler      = testHandler;
	}

	static GcpHttpClient forTesting(RequestHandler handler)
	{
		return new GcpHttpClient(Duration.ofSeconds(5), SHARED_SSL_SOCKET_FACTORY, handler);
	}

	public static HttpTransportFactory getGoogleTransportFactory()
	{
		return GOOGLE_TRANSPORT_FACTORY;
	}

	static boolean isPreferIpv4()
	{
		return _preferIpv4;
	}

	static void resetPreferIpv4ForTests()
	{
		_preferIpv4 = false;
	}

	public Response get(String url, String bearerToken, Duration readTimeout)
	throws IOException
	{
		return execute("GET", url, bearerToken, null, readTimeout);
	}

	public Response postJson(String url, String bearerToken, String jsonBody, Duration readTimeout)
	throws IOException
	{
		return execute("POST", url, bearerToken, jsonBody != null ? jsonBody : "{}", readTimeout);
	}

	public CompletableFuture<Response> getAsync(String url, String bearerToken, Duration readTimeout)
	{
		return CompletableFuture.supplyAsync(() -> {
			try
			{
				return get(url, bearerToken, readTimeout);
			}
			catch (IOException ex)
			{
				throw new CompletionException(ex);
			}
		}, ASYNC_POOL);
	}

	private Response execute(String method, String urlStr, String bearerToken, String jsonBody, Duration readTimeout)
	throws IOException
	{
		if (_testHandler != null)
			return _testHandler.execute(method, urlStr, bearerToken, jsonBody, readTimeout);

		int readTimeoutMs = readTimeout != null ? (int) Math.min(Integer.MAX_VALUE, Math.max(1000L, readTimeout.toMillis())) : 15_000;
		URL url = URI.create(urlStr).toURL();

		HttpURLConnection conn = (HttpURLConnection) url.openConnection();
		if (conn instanceof HttpsURLConnection)
		{
			((HttpsURLConnection) conn).setSSLSocketFactory(_sslSocketFactory);
		}
		conn.setRequestMethod(method);
		conn.setConnectTimeout(_connectTimeoutMs);
		conn.setReadTimeout(readTimeoutMs);
		conn.setInstanceFollowRedirects(true);
		conn.setRequestProperty("Accept", "application/json");
		conn.setRequestProperty("Accept-Encoding", "gzip");
		if (StringUtil.hasValue(bearerToken))
			conn.setRequestProperty("Authorization", "Bearer " + bearerToken);

		if ("POST".equals(method) && jsonBody != null)
		{
			byte[] payload = jsonBody.getBytes(StandardCharsets.UTF_8);
			conn.setDoOutput(true);
			conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
			conn.setFixedLengthStreamingMode(payload.length);
			try (OutputStream out = conn.getOutputStream())
			{
				out.write(payload);
			}
		}

		int status = conn.getResponseCode();
		InputStream raw = (status >= 400) ? conn.getErrorStream() : conn.getInputStream();
		if (raw == null)
			return new Response(status, "");

		boolean gzip = "gzip".equalsIgnoreCase(conn.getContentEncoding());
		try (InputStream in = gzip ? new GZIPInputStream(raw) : raw)
		{
			String body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			return new Response(status, body);
		}
	}

	/**
	 * {@link SSLSocketFactory} that establishes the underlying TCP socket via multi-address fallback
	 * ({@link InetAddress#getAllByName(String)}) before layering TLS + SNI on top.
	 */
	static final class MultiAddressSSLSocketFactory
	extends SSLSocketFactory
	{
		private final SSLSocketFactory _delegate;
		private final AddressResolver  _resolver;
		private final SocketConnector  _connector;

		MultiAddressSSLSocketFactory(SSLSocketFactory delegate, AddressResolver resolver, SocketConnector connector)
		{
			_delegate  = delegate;
			_resolver  = resolver;
			_connector = connector;
		}

		@Override
		public String[] getDefaultCipherSuites()
		{
			return _delegate.getDefaultCipherSuites();
		}

		@Override
		public String[] getSupportedCipherSuites()
		{
			return _delegate.getSupportedCipherSuites();
		}

		@Override
		public Socket createSocket()
		throws SocketException
		{
			// Returned to HttpsClient.createSocket(); NetworkClient.doConnect() connects it, and HttpsClient.afterConnect()
			// wraps the unwrapped connected java.net.Socket in an SSLSocket via createSocket(Socket, String, int, boolean).
			return new MultiAddressSocket(_resolver, _connector);
		}

		@Override
		public Socket createSocket(Socket s, String host, int port, boolean autoClose)
		throws IOException
		{
			Socket raw = (s instanceof MultiAddressSocket) ? ((MultiAddressSocket) s).getConnectedSocket() : s;
			return _delegate.createSocket(raw, host, port, autoClose);
		}

		@Override
		public Socket createSocket(String host, int port)
		throws IOException
		{
			Socket raw = connectMultiAddress(host, null, port, 10_000, 0, _resolver, _connector);
			return wrapOrClose(raw, host, port);
		}

		@Override
		public Socket createSocket(String host, int port, InetAddress localHost, int localPort)
		throws IOException
		{
			Socket raw = connectMultiAddress(host, null, port, 10_000, 0, _resolver, _connector);
			return wrapOrClose(raw, host, port);
		}

		@Override
		public Socket createSocket(InetAddress host, int port)
		throws IOException
		{
			Socket raw = connectMultiAddress(host.getHostName(), host, port, 10_000, 0, _resolver, _connector);
			return wrapOrClose(raw, host.getHostName(), port);
		}

		@Override
		public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort)
		throws IOException
		{
			Socket raw = connectMultiAddress(address.getHostName(), address, port, 10_000, 0, _resolver, _connector);
			return wrapOrClose(raw, address.getHostName(), port);
		}

		private Socket wrapOrClose(Socket raw, String host, int port)
		throws IOException
		{
			try
			{
				return _delegate.createSocket(raw, host, port, true);
			}
			catch (IOException ex)
			{
				try { raw.close(); } catch (IOException ignore) {}
				throw ex;
			}
		}
	}

	static Socket connectMultiAddress(
		String          host,
		InetAddress     fallbackSingleAddr,
		int             port,
		int             connectTimeoutMs,
		int             soTimeoutMs,
		AddressResolver resolver,
		SocketConnector connector)
	throws IOException
	{
		List<InetAddress> candidates = resolveOrderedCandidates(host, fallbackSingleAddr, resolver);

		IOException firstEx        = null;
		IOException lastEx         = null;
		String      failedIpv6Addr = null;
		IOException failedIpv6Ex   = null;
		String      failedIpv4Addr = null;

		for (InetAddress addr : candidates)
		{
			try
			{
				Socket connected = connector.connect(addr, port, connectTimeoutMs, soTimeoutMs);

				if (failedIpv6Addr != null && addr instanceof Inet4Address)
				{
					if (!_preferIpv4)
					{
						_preferIpv4 = true;
						_logger.info("GCP HTTPS connection to '" + host + "' via IPv6 (" + failedIpv6Addr + ") failed ("
							+ failedIpv6Ex.getMessage() + "); connected via IPv4 (" + addr.getHostAddress()
							+ "). Preferring IPv4 for subsequent GCP API connections.");
					}
				}
				else if (failedIpv4Addr != null && addr instanceof Inet6Address && _preferIpv4)
				{
					_preferIpv4 = false;
				}

				return connected;
			}
			catch (IOException ex)
			{
				if (addr instanceof Inet6Address && failedIpv6Addr == null)
				{
					failedIpv6Addr = addr.getHostAddress();
					failedIpv6Ex   = ex;
				}
				else if (addr instanceof Inet4Address && failedIpv4Addr == null)
				{
					failedIpv4Addr = addr.getHostAddress();
				}

				if (firstEx == null)
					firstEx = ex;
				else if (firstEx != ex)
					ex.addSuppressed(firstEx);
				lastEx = ex;
			}
		}

		throw (lastEx != null) ? lastEx : new SocketException("No addresses resolved for host '" + host + "'");
	}

	static List<InetAddress> resolveOrderedCandidates(String host, InetAddress fallbackSingleAddr, AddressResolver resolver)
	throws UnknownHostException
	{
		InetAddress[] resolved = null;
		if (StringUtil.hasValue(host))
		{
			try
			{
				resolved = resolver.resolve(host);
			}
			catch (UnknownHostException ex)
			{
				if (fallbackSingleAddr == null)
					throw ex;
			}
		}

		if (resolved == null || resolved.length == 0)
		{
			if (fallbackSingleAddr != null)
			{
				List<InetAddress> single = new ArrayList<>(1);
				single.add(fallbackSingleAddr);
				return single;
			}
			throw new UnknownHostException("Unable to resolve host '" + host + "'");
		}

		List<InetAddress> ordered = new ArrayList<>(resolved.length);
		if (_preferIpv4)
		{
			for (InetAddress a : resolved)
				if (a instanceof Inet4Address)
					ordered.add(a);
			for (InetAddress a : resolved)
				if (!(a instanceof Inet4Address))
					ordered.add(a);
		}
		else
		{
			for (InetAddress a : resolved)
				ordered.add(a);
		}
		return ordered;
	}

	/**
	 * Lightweight pre-TLS socket wrapper (no native FD of its own via <code>super((SocketImpl) null)</code>)
	 * that connects across multiple {@link InetAddress} candidates and then hands its real connected {@link Socket}
	 * to {@link MultiAddressSSLSocketFactory#createSocket(Socket, String, int, boolean)}.
	 */
	private static final class MultiAddressSocket
	extends Socket
	{
		private final AddressResolver _resolver;
		private final SocketConnector _connector;
		private       Socket          _connectedSocket;
		private       int             _pendingSoTimeout = 0;
		private       boolean         _closed           = false;

		MultiAddressSocket(AddressResolver resolver, SocketConnector connector)
		throws SocketException
		{
			super((SocketImpl) null);
			_resolver  = resolver;
			_connector = connector;
		}

		Socket getConnectedSocket()
		throws SocketException
		{
			if (_connectedSocket == null)
				throw new SocketException("Socket is not connected");
			return _connectedSocket;
		}

		@Override
		public void connect(SocketAddress endpoint)
		throws IOException
		{
			connect(endpoint, 0);
		}

		@Override
		public void connect(SocketAddress endpoint, int timeout)
		throws IOException
		{
			if (_closed)
				throw new SocketException("Socket is closed");
			if (!(endpoint instanceof InetSocketAddress))
				throw new IllegalArgumentException("Unsupported SocketAddress type: " + endpoint);

			InetSocketAddress isa = (InetSocketAddress) endpoint;
			_connectedSocket = connectMultiAddress(
				isa.getHostString(),
				isa.getAddress(),
				isa.getPort(),
				timeout,
				_pendingSoTimeout,
				_resolver,
				_connector);
		}

		@Override
		public InputStream getInputStream()
		throws IOException
		{
			return getConnectedSocket().getInputStream();
		}

		@Override
		public OutputStream getOutputStream()
		throws IOException
		{
			return getConnectedSocket().getOutputStream();
		}

		@Override
		public synchronized void setSoTimeout(int timeout)
		throws SocketException
		{
			_pendingSoTimeout = timeout;
			if (_connectedSocket != null)
				_connectedSocket.setSoTimeout(timeout);
		}

		@Override
		public synchronized int getSoTimeout()
		throws SocketException
		{
			return _connectedSocket != null ? _connectedSocket.getSoTimeout() : _pendingSoTimeout;
		}

		@Override
		public void setTcpNoDelay(boolean on)
		throws SocketException
		{
			if (_connectedSocket != null)
				_connectedSocket.setTcpNoDelay(on);
		}

		@Override
		public boolean getTcpNoDelay()
		throws SocketException
		{
			return _connectedSocket != null && _connectedSocket.getTcpNoDelay();
		}

		@Override
		public void setKeepAlive(boolean on)
		throws SocketException
		{
			if (_connectedSocket != null)
				_connectedSocket.setKeepAlive(on);
		}

		@Override
		public boolean getKeepAlive()
		throws SocketException
		{
			return _connectedSocket != null && _connectedSocket.getKeepAlive();
		}

		@Override
		public boolean isConnected()
		{
			return _connectedSocket != null && _connectedSocket.isConnected();
		}

		@Override
		public boolean isClosed()
		{
			return _closed || (_connectedSocket != null && _connectedSocket.isClosed());
		}

		@Override
		public boolean isBound()
		{
			return _connectedSocket != null && _connectedSocket.isBound();
		}

		@Override
		public InetAddress getInetAddress()
		{
			return _connectedSocket != null ? _connectedSocket.getInetAddress() : null;
		}

		@Override
		public InetAddress getLocalAddress()
		{
			return _connectedSocket != null ? _connectedSocket.getLocalAddress() : null;
		}

		@Override
		public int getPort()
		{
			return _connectedSocket != null ? _connectedSocket.getPort() : 0;
		}

		@Override
		public int getLocalPort()
		{
			return _connectedSocket != null ? _connectedSocket.getLocalPort() : -1;
		}

		@Override
		public SocketAddress getRemoteSocketAddress()
		{
			return _connectedSocket != null ? _connectedSocket.getRemoteSocketAddress() : null;
		}

		@Override
		public SocketAddress getLocalSocketAddress()
		{
			return _connectedSocket != null ? _connectedSocket.getLocalSocketAddress() : null;
		}

		@Override
		public synchronized void close()
		throws IOException
		{
			_closed = true;
			if (_connectedSocket != null)
				_connectedSocket.close();
		}
	}
}
