package com.archos.mediaprovider.video;
import android.content.Context;
import android.content.SharedPreferences;
import androidx.preference.PreferenceManager;
/** New-session real viewing gate; historical explicit watched records remain authoritative. */
public final class SupernovaViewingPolicy {
 public static boolean eligible(Context c,long id){
  if(!SupernovaLibraryPolicy.retainsRecords(c))return true;
  SharedPreferences prefs=PreferenceManager.getDefaultSharedPreferences(c);String key="supernova_viewed_eligible:"+id;
  return !prefs.contains(key)||prefs.getBoolean(key,false);
 }
 private SupernovaViewingPolicy(){}
}
