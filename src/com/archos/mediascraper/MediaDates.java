package com.archos.mediascraper;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The "2026-03-04" dates of films, shows and episodes. A SimpleDateFormat used by two threads at once mixes their
 * dates up or throws, and several titles are matched at the same time, so each thread has its own.
 */
final class MediaDates
{
    private static final Logger log = LoggerFactory.getLogger(MediaDates.class);
    private static final ThreadLocal<SimpleDateFormat> DAY =
        ThreadLocal.withInitial(() -> new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT));

    private MediaDates()
    {
    }

    /** The day named, or 1 January 1970 ("no date") when there is none or it isn't a date. */
    static Date parse(String day)
    {
        if (day == null || day.isEmpty())
        {
            return new Date(0);
        }
        try
        {
            return DAY.get().parse(day);
        }
        catch (ParseException notADate)
        {
            log.warn("Not a date: [{}]", day);
            return new Date(0);
        }
    }

    static String format(Date day)
    {
        return DAY.get().format(day);
    }
}
