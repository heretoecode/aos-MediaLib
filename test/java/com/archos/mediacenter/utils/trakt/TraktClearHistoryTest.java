package com.archos.mediacenter.utils.trakt;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import android.app.Application;
import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;
import com.archos.environment.ArchosUtils;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** Clear viewing history › On Trakt too (0.160.5, R284): every viewing goes, a page at a time, and nothing else. */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 33)
public class TraktClearHistoryTest
{
    private static final String TWO = "[{\"id\":11,\"type\":\"movie\"},{\"id\":12,\"type\":\"episode\"}]";
    private static final String ONE = "[{\"id\":13,\"type\":\"movie\"}]";
    private final List<String> asked = new ArrayList<>();
    private final Deque<String> answers = new ArrayDeque<>();
    private long pause;

    @Before public void noWaiting()
    {
        pause = Trakt.sPauseBetweenChangesMs;
        Trakt.sPauseBetweenChangesMs = 0;
        Application app = ApplicationProvider.getApplicationContext();
        ArchosUtils.setGlobalContext(app);
        PreferenceManager.getDefaultSharedPreferences(app)
            .edit()
            .putString(Trakt.KEY_TRAKT_ACCESS_TOKEN, "fixture-access")
            .commit();
    }

    @After public void waitAgain()
    {
        Trakt.sPauseBetweenChangesMs = pause;
    }

    @Test public void everyPageGoesUntilNothingIsLeft()
    {
        Trakt.Result result = clear(TWO, "{\"deleted\":{\"movies\":1,\"episodes\":1}}", ONE,
                                    "{\"deleted\":{\"movies\":1,\"episodes\":0}}", "[]");
        assertEquals(Trakt.Status.SUCCESS, result.status);
        assertEquals(List.of("GET /sync/history ", "POST /sync/history/remove {\"ids\":[11,12]}", "GET /sync/history ",
                             "POST /sync/history/remove {\"ids\":[13]}", "GET /sync/history "),
                     asked);
    }

    @Test public void anEmptyHistoryChangesNothing()
    {
        assertEquals(Trakt.Status.SUCCESS, clear("[]").status);
        assertEquals(List.of("GET /sync/history "), asked);
    }

    @Test public void aRefusalStopsAndSaysSo()
    {
        assertNotEquals(Trakt.Status.SUCCESS, clear(TWO, "500").status);
        assertEquals(2, asked.size());
    }

    @Test public void anAnswerThatNothingWentIsNotAskedForEver()
    {
        assertNotEquals(Trakt.Status.SUCCESS,
                        clear(TWO, "{\"deleted\":{\"movies\":0,\"episodes\":0}}", TWO, TWO).status);
        assertEquals(2, asked.size());
    }

    private Trakt.Result clear(String... replies)
    {
        answers.addAll(Arrays.asList(replies));
        Trakt.MyTraktV2 client = new Trakt.MyTraktV2("key", "secret", "nova.trakt://auth") {
            @Override protected void setOkHttpClientDefaults(OkHttpClient.Builder builder)
            {
                super.setOkHttpClientDefaults(builder);
                builder.addInterceptor(chain -> {
                    Request request = chain.request();
                    okio.Buffer body = new okio.Buffer();
                    if (request.body() != null)
                    {
                        request.body().writeTo(body);
                    }
                    asked.add(request.method() + " " + request.url().encodedPath() + " " + body.readUtf8());
                    String answer = answers.remove();
                    boolean refused = answer.equals("500");
                    return new Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(refused ? 500 : 200)
                        .message("Local test response")
                        .body(ResponseBody.create(refused ? "{}" : answer, MediaType.get("application/json")))
                        .build();
                });
            }
        };
        return new Trakt(ApplicationProvider.getApplicationContext(), client).clearWatchedHistory();
    }
}
