package io.virtualapp.home.models;

import android.os.Parcel;
import android.os.Parcelable;

/**
 * @author Lody
 */

public class AppInfoLite implements Parcelable {

    public static final Creator<AppInfoLite> CREATOR = new Creator<AppInfoLite>() {
        @Override
        public AppInfoLite createFromParcel(Parcel source) {
            return new AppInfoLite(source);
        }

        @Override
        public AppInfoLite[] newArray(int size) {
            return new AppInfoLite[size];
        }
    };
    public String packageName;
    public String path;
    public boolean fastOpen;
    public boolean disableMultiVersion;
    public int cloneCount = 1;

    public AppInfoLite(String packageName, String path, boolean fastOpen, boolean disableMultiVersion) {
        this(packageName, path, fastOpen, disableMultiVersion, 1);
    }

    public AppInfoLite(String packageName, String path, boolean fastOpen, boolean disableMultiVersion, int cloneCount) {
        this.packageName = packageName;
        this.path = path;
        this.fastOpen = fastOpen;
        this.disableMultiVersion = disableMultiVersion;
        this.cloneCount = Math.max(1, cloneCount);
    }

    protected AppInfoLite(Parcel in) {
        this.packageName = in.readString();
        this.path = in.readString();
        this.fastOpen = in.readByte() != 0;
        this.disableMultiVersion = in.readByte() != 0;
        this.cloneCount = in.dataAvail() > 0 ? Math.max(1, in.readInt()) : 1;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeString(this.packageName);
        dest.writeString(this.path);
        dest.writeByte(this.fastOpen ? (byte) 1 : (byte) 0);
        dest.writeByte(this.disableMultiVersion ? (byte) 1 : (byte) 0);
        dest.writeInt(Math.max(1, this.cloneCount));
    }
}
