package javax.bluetooth;
public interface ServiceRecord {
    public static final int NOAUTHENTICATE_NOENCRYPT = 0;
    public static final int AUTHENTICATE_NOENCRYPT = 1;
    public static final int AUTHENTICATE_ENCRYPT = 2;
    public String getConnectionURL(int requiredSecurity, boolean mustBeMaster);
}
