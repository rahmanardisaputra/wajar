-injars build/unverified.jar
-outjars dist/MiniBrowser.jar
-libraryjars ../j2me/lib/cldcapi11.jar
-libraryjars ../j2me/lib/midpapi20.jar

-microedition
-target 1.3
-dontusemixedcaseclassnames
-dontnote
-keep public class * extends javax.microedition.midlet.MIDlet
