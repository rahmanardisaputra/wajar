-injars build/unverified.jar
-outjars dist/NokiaWA.jar
-libraryjars lib/cldcapi11.jar
-libraryjars lib/midpapi20.jar

-microedition
-target 1.3
-dontusemixedcaseclassnames
-dontnote
-keep public class * extends javax.microedition.midlet.MIDlet
