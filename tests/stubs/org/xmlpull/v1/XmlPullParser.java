package org.xmlpull.v1;
import java.io.*;
import java.util.*;
import java.util.regex.*;
/** Minimal JVM stub for tests only (not shipped): tokenises tags/text. */
public interface XmlPullParser {
    int START_DOCUMENT=0, END_DOCUMENT=1, START_TAG=2, END_TAG=3, TEXT=4;
    String FEATURE_PROCESS_NAMESPACES="http://xmlpull.org/v1/doc/features.html#process-namespaces";
    String FEATURE_PROCESS_DOCDECL="http://xmlpull.org/v1/doc/features.html#process-docdecl";
    void setFeature(String f, boolean v);
    void setInput(InputStream in, String enc) throws Exception;
    int getEventType();
    String getName();
    String getText();
    int next() throws Exception;
    class Impl implements XmlPullParser {
        private final List<Object[]> events=new ArrayList<>(); private int idx=-1;
        public void setFeature(String f, boolean v) {}
        public void setInput(InputStream in, String enc) throws Exception {
            String xml=new String(in.readAllBytes(), enc==null?"UTF-8":enc);
            Matcher m=Pattern.compile("<(/?)([A-Za-z0-9_:.-]+)([^>]*)>|([^<]+)").matcher(xml);
            while(m.find()){
                if(m.group(4)!=null){ if(!m.group(4).trim().isEmpty())
                    events.add(new Object[]{TEXT,null,m.group(4)}); }
                else if(m.group(2).startsWith("?")||m.group(2).startsWith("!")) continue;
                else {
                    String name=m.group(2); int c=name.indexOf(':');
                    if(c>=0) name=name.substring(c+1);
                    boolean self=m.group(3)!=null&&m.group(3).trim().endsWith("/");
                    if("/".equals(m.group(1))) events.add(new Object[]{END_TAG,name,null});
                    else { events.add(new Object[]{START_TAG,name,null});
                        if(self) events.add(new Object[]{END_TAG,name,null}); }
                }
            }
            events.add(new Object[]{END_DOCUMENT,null,null});
        }
        public int getEventType(){ return idx<0?START_DOCUMENT:(Integer)events.get(idx)[0]; }
        public String getName(){ return idx<0?null:(String)events.get(idx)[1]; }
        public String getText(){ return idx<0?null:(String)events.get(idx)[2]; }
        public int next(){ if(idx<events.size()-1) idx++; return getEventType(); }
    }
}
