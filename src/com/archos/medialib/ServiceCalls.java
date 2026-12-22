package com.archos.medialib;

import java.io.IOException;
import java.net.UnknownHostException;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.Response;

/**
 * How an online service answered, for the app's diagnostics: which service, how long, and how it ended. Added to each
 * web client; it changes no request and no answer, and passes on no address, key or text. An answer that came whole
 * from the disk cache asked nothing of the service, so it is not told.
 */
public final class ServiceCalls implements Interceptor
{
    public enum Outcome
    {
        ANSWERED,
        FAILED,
        OFFLINE,
        CANCELLED
    }

    public interface Listener
    {
        void called(String service, int status, long millis, Outcome outcome);
    }

    private static final ServiceCalls ONE = new ServiceCalls();
    private static volatile Listener listener;

    private ServiceCalls()
    {
    }

    public static ServiceCalls watch()
    {
        return ONE;
    }

    /** One listener for the whole app; null stops it. */
    public static void listen(Listener wanted)
    {
        listener = wanted;
    }

    @Override
    public Response intercept(Chain chain) throws IOException
    {
        Listener told = listener;
        if (told == null)
        {
            return chain.proceed(chain.request());
        }
        String service = service(chain.request().url());
        long started = System.nanoTime();
        try
        {
            Response response = chain.proceed(chain.request());
            if (response.networkResponse() != null)
            {
                tell(told, service, response.code(), started, Outcome.ANSWERED);
            }
            return response;
        }
        catch (IOException failure)
        {
            Outcome outcome = chain.call().isCanceled() ? Outcome.CANCELLED
                : failure instanceof UnknownHostException ? Outcome.OFFLINE : Outcome.FAILED;
            tell(told, service, 0, started, outcome);
            throw failure;
        }
    }

    private static void tell(Listener told, String service, int status, long started, Outcome outcome)
    {
        try
        {
            told.called(service, status, (System.nanoTime() - started) / 1_000_000, outcome);
        }
        catch (RuntimeException ignored)
        {
            // Diagnostics never change an answer.
        }
    }

    /**
     * The service behind an address. Where to watch is JustWatch's list, asked through TMDB. Pure.
     */
    public static String service(HttpUrl url)
    {
        String host = url.host();
        String path = url.encodedPath();
        if (host.endsWith("justwatch.com"))
        {
            return "justwatch";
        }
        if (host.endsWith("themoviedb.org") || host.endsWith("tmdb.org"))
        {
            return path.contains("/watch") ? "justwatch" : "tmdb";
        }
        if (host.endsWith("trakt.tv"))
        {
            return "trakt";
        }
        if (host.endsWith("omdbapi.com"))
        {
            return "omdb";
        }
        if (host.contains("introdb"))
        {
            return "introdb";
        }
        return "other";
    }
}
