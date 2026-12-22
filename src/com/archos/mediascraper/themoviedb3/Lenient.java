package com.archos.mediascraper.themoviedb3;

import com.uwetrottmann.tmdb2.entities.Image;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** TMDB leaves fields out. A missing extra is left out of the title; it never loses the title itself. */
final class Lenient
{
    private Lenient()
    {
    }

    /** The list without its holes, or an empty one when TMDB sent none. */
    static <T> List<T> list(List<T> answered)
    {
        if (answered == null)
            return Collections.emptyList();
        List<T> whole = new ArrayList<>(answered);
        whole.removeIf(Objects::isNull);
        return whole;
    }

    /** The score to one decimal place; no score is 0, as for a title nobody has rated. */
    static float score(Double average)
    {
        return average == null ? 0f : Math.round(average.floatValue() * 10) / 10.0f;
    }

    static int number(Integer value)
    {
        return value == null ? 0 : value;
    }

    /** Best rated first; a picture without a rating comes last. */
    static int byRating(Image one, Image other)
    {
        return Double.compare(rating(other), rating(one));
    }

    private static double rating(Image image)
    {
        return image.vote_average == null ? 0 : image.vote_average;
    }

    static String lower(String text)
    {
        return text == null ? "" : text.toLowerCase();
    }
}
