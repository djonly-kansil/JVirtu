package com.lody.virtual.helper.compat;

import android.annotation.TargetApi;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;

import com.lody.virtual.helper.utils.FileUtils;
import com.lody.virtual.helper.utils.Reflect;
import com.lody.virtual.helper.utils.VLog;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import mirror.com.android.internal.content.NativeLibraryHelper;
import mirror.dalvik.system.VMRuntime;

public class NativeLibraryHelperCompat {

	private static final String TAG = NativeLibraryHelperCompat.class.getSimpleName();
	private static final int COPY_BUFFER_SIZE = 32 * 1024;

	/**
	 * Extracts native libraries (*.so) from an APK file or a split-APK directory
	 * into {@code sharedLibraryDir}. Uses pure Java ZipFile extraction first so it
	 * works reliably on Android 12-16 without hidden API restrictions, and falls
	 * back to {@code NativeLibraryHelper} only if zip extraction fails.
	 *
	 * @return number of native libraries available/extracted (>= 0), or -1 on error.
	 */
	public static int copyNativeBinaries(File apkFile, File sharedLibraryDir) {
		if (apkFile == null || !apkFile.exists() || sharedLibraryDir == null) {
			return -1;
		}
		if (!sharedLibraryDir.exists() && !sharedLibraryDir.mkdirs()) {
			VLog.e(TAG, "Unable to create native lib dir: %s", sharedLibraryDir.getPath());
			return -1;
		}
		if (apkFile.isDirectory()) {
			int total = 0;
			File[] files = apkFile.listFiles((dir, name) -> name != null && name.toLowerCase().endsWith(".apk"));
			if (files != null) {
				for (File f : files) {
					int res = copyNativeBinaries(f, sharedLibraryDir);
					if (res > 0) {
						total += res;
					}
				}
			}
			chmodLibDir(sharedLibraryDir);
			return total;
		}

		int extracted = extractNativeBinariesFromZip(apkFile, sharedLibraryDir);
		if (extracted >= 0) {
			chmodLibDir(sharedLibraryDir);
			return extracted;
		}

		int legacyRes;
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
			legacyRes = copyNativeBinariesAfterL(apkFile, sharedLibraryDir);
		} else {
			legacyRes = copyNativeBinariesBeforeL(apkFile, sharedLibraryDir);
		}
		chmodLibDir(sharedLibraryDir);
		return legacyRes;
	}

	/**
	 * Returns true if {@code libDir} contains at least one non-empty *.so file.
	 */
	public static boolean hasNativeLibs(File libDir) {
		if (libDir == null || !libDir.isDirectory()) {
			return false;
		}
		File[] files = libDir.listFiles();
		if (files == null) {
			return false;
		}
		for (File f : files) {
			if (f.isFile() && f.getName().endsWith(".so") && f.length() > 0) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Copies *.so files from a source directory (such as the host package's nativeLibraryDir)
	 * into {@code destLibDir}, skipping files that already exist with matching size.
	 */
	public static int copyNativeLibsFromDir(File srcLibDir, File destLibDir) {
		if (srcLibDir == null || !srcLibDir.isDirectory() || destLibDir == null) {
			return 0;
		}
		if (!destLibDir.exists() && !destLibDir.mkdirs()) {
			return 0;
		}
		File[] files = srcLibDir.listFiles();
		if (files == null) {
			return 0;
		}
		int count = 0;
		byte[] buffer = new byte[COPY_BUFFER_SIZE];
		for (File src : files) {
			if (!src.isFile() || !src.getName().endsWith(".so") || src.length() <= 0) {
				continue;
			}
			File dst = new File(destLibDir, src.getName());
			if (dst.exists() && dst.length() == src.length()) {
				count++;
				continue;
			}
			File tmp = new File(destLibDir, src.getName() + ".tmp");
			try (FileInputStream in = new FileInputStream(src);
				 FileOutputStream out = new FileOutputStream(tmp)) {
				int read;
				while ((read = in.read(buffer)) != -1) {
					out.write(buffer, 0, read);
				}
				out.flush();
				if (dst.exists()) {
					//noinspection ResultOfMethodCallIgnored
					dst.delete();
				}
				if (!tmp.renameTo(dst)) {
					FileUtils.copyFile(src, dst);
					//noinspection ResultOfMethodCallIgnored
					tmp.delete();
				}
				markLibReadableExecutable(dst);
				count++;
			} catch (Throwable e) {
				//noinspection ResultOfMethodCallIgnored
				tmp.delete();
				VLog.w(TAG, "Failed to copy native lib %s: %s", src.getName(), e.getMessage());
			}
		}
		chmodLibDir(destLibDir);
		return count;
	}

	private static int extractNativeBinariesFromZip(File apkFile, File sharedLibraryDir) {
		try (ZipFile zipFile = new ZipFile(apkFile)) {
			Set<String> abiSet = collectAbisFromZip(zipFile);
			if (abiSet.isEmpty()) {
				return 0;
			}
			String selectedAbi = selectBestAbi(abiSet);
			if (selectedAbi == null) {
				VLog.e(TAG, "No compatible ABI in [%s], found=%s, is64Bit=%s",
						apkFile.getPath(), abiSet, isCurrentProcess64Bit());
				return -1;
			}
			String prefix = "lib/" + selectedAbi + "/";
			int count = 0;
			byte[] buffer = new byte[COPY_BUFFER_SIZE];
			Enumeration<? extends ZipEntry> entries = zipFile.entries();
			while (entries.hasMoreElements()) {
				ZipEntry entry = entries.nextElement();
				if (entry.isDirectory()) {
					continue;
				}
				String name = entry.getName();
				if (!name.startsWith(prefix) || !name.endsWith(".so") || name.contains("../")) {
					continue;
				}
				String fileName = name.substring(prefix.length());
				if (fileName.isEmpty() || fileName.contains("/") || fileName.contains("\\")) {
					continue;
				}
				File outFile = new File(sharedLibraryDir, fileName);
				long entrySize = entry.getSize();
				if (outFile.exists() && entrySize > 0 && outFile.length() == entrySize) {
					markLibReadableExecutable(outFile);
					count++;
					continue;
				}
				File tmpFile = new File(sharedLibraryDir, fileName + ".tmp");
				try (InputStream in = zipFile.getInputStream(entry);
					 FileOutputStream out = new FileOutputStream(tmpFile)) {
					int read;
					while ((read = in.read(buffer)) != -1) {
						out.write(buffer, 0, read);
					}
					out.flush();
				} catch (IOException e) {
					//noinspection ResultOfMethodCallIgnored
					tmpFile.delete();
					VLog.e(TAG, "Failed extracting %s from %s: %s", name, apkFile.getPath(), e.getMessage());
					continue;
				}
				if (outFile.exists()) {
					//noinspection ResultOfMethodCallIgnored
					outFile.delete();
				}
				if (!tmpFile.renameTo(outFile)) {
					try {
						FileUtils.copyFile(tmpFile, outFile);
					} finally {
						//noinspection ResultOfMethodCallIgnored
						tmpFile.delete();
					}
				}
				markLibReadableExecutable(outFile);
				count++;
			}
			VLog.i(TAG, "Extracted %d native libs (abi=%s) from %s to %s",
					count, selectedAbi, apkFile.getName(), sharedLibraryDir.getPath());
			return count;
		} catch (Throwable e) {
			VLog.w(TAG, "Zip native lib extraction failed for %s: %s", apkFile.getPath(), e.getMessage());
			return -1;
		}
	}

	private static Set<String> collectAbisFromZip(ZipFile zipFile) {
		Set<String> supportedABIs = new HashSet<>();
		Enumeration<? extends ZipEntry> entries = zipFile.entries();
		while (entries.hasMoreElements()) {
			ZipEntry entry = entries.nextElement();
			String name = entry.getName();
			if (name.contains("../")) {
				continue;
			}
			if (name.startsWith("lib/") && !entry.isDirectory() && name.endsWith(".so")) {
				int firstSlash = name.indexOf('/');
				int lastSlash = name.lastIndexOf('/');
				if (lastSlash > firstSlash) {
					supportedABIs.add(name.substring(firstSlash + 1, lastSlash));
				}
			}
		}
		return supportedABIs;
	}

	public static boolean isCurrentProcess64Bit() {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
			return Process.is64Bit();
		}
		try {
			Object runtime = VMRuntime.getRuntime.call();
			return Boolean.TRUE.equals(VMRuntime.is64Bit.call(runtime));
		} catch (Throwable ignored) {
			return false;
		}
	}

	public static String getCurrentProcessPrimaryAbi() {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
			if (isCurrentProcess64Bit()) {
				if (Build.SUPPORTED_64_BIT_ABIS.length > 0) {
					return Build.SUPPORTED_64_BIT_ABIS[0];
				}
			} else if (Build.SUPPORTED_32_BIT_ABIS.length > 0) {
				return Build.SUPPORTED_32_BIT_ABIS[0];
			}
			if (Build.SUPPORTED_ABIS.length > 0) {
				return Build.SUPPORTED_ABIS[0];
			}
		}
		return Build.CPU_ABI;
	}

	private static String selectBestAbi(Set<String> availableAbis) {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
			String[] preferred = isCurrentProcess64Bit()
					? Build.SUPPORTED_64_BIT_ABIS
					: Build.SUPPORTED_32_BIT_ABIS;
			for (String abi : preferred) {
				if (availableAbis.contains(abi)) {
					return abi;
				}
			}
			return null;
		}
		if (availableAbis.contains(Build.CPU_ABI)) {
			return Build.CPU_ABI;
		}
		if (availableAbis.contains(Build.CPU_ABI2)) {
			return Build.CPU_ABI2;
		}
		return null;
	}

	private static void chmodLibDir(File libDir) {
		if (libDir == null || !libDir.exists()) {
			return;
		}
		//noinspection ResultOfMethodCallIgnored
		libDir.setReadable(true, false);
		//noinspection ResultOfMethodCallIgnored
		libDir.setExecutable(true, false);
		try {
			FileUtils.chmod(libDir.getAbsolutePath(), FileUtils.FileMode.MODE_755);
		} catch (Throwable ignored) {
		}
	}

	private static void markLibReadableExecutable(File libFile) {
		if (libFile == null || !libFile.exists()) {
			return;
		}
		//noinspection ResultOfMethodCallIgnored
		libFile.setWritable(false, false);
		//noinspection ResultOfMethodCallIgnored
		libFile.setReadable(true, false);
		//noinspection ResultOfMethodCallIgnored
		libFile.setExecutable(true, false);
		try {
			FileUtils.chmod(libFile.getAbsolutePath(), 0555);
		} catch (Throwable ignored) {
		}
	}

	private static int copyNativeBinariesBeforeL(File apkFile, File sharedLibraryDir) {
		try {
			return Reflect.on(NativeLibraryHelper.TYPE).call("copyNativeBinariesIfNeededLI", apkFile, sharedLibraryDir)
					.get();
		} catch (Throwable e) {
			e.printStackTrace();
		}
		return -1;
	}

	@TargetApi(Build.VERSION_CODES.LOLLIPOP)
	private static int copyNativeBinariesAfterL(File apkFile, File sharedLibraryDir) {
		try {
			Object handle = NativeLibraryHelper.Handle.create.call(apkFile);
			if (handle == null) {
				return -1;
			}

			String abi = null;
			Set<String> abiSet = getABIsFromApk(apkFile.getAbsolutePath());
			if (abiSet == null || abiSet.isEmpty()) {
				return 0;
			}
			boolean is64Bit = isCurrentProcess64Bit();
			if (is64Bit && isVM64(abiSet)) {
				if (Build.SUPPORTED_64_BIT_ABIS.length > 0) {
					int abiIndex = NativeLibraryHelper.findSupportedAbi.call(handle, Build.SUPPORTED_64_BIT_ABIS);
					if (abiIndex >= 0) {
						abi = Build.SUPPORTED_64_BIT_ABIS[abiIndex];
					}
				}
			} else {
				if (Build.SUPPORTED_32_BIT_ABIS.length > 0) {
					int abiIndex = NativeLibraryHelper.findSupportedAbi.call(handle, Build.SUPPORTED_32_BIT_ABIS);
					if (abiIndex >= 0) {
						abi = Build.SUPPORTED_32_BIT_ABIS[abiIndex];
					}
				}
			}

			if (abi == null) {
				VLog.e(TAG, "Not match any abi [%s].", apkFile.getPath());
				return -1;
			}
			return NativeLibraryHelper.copyNativeBinaries.call(handle, sharedLibraryDir, abi);
		} catch (Throwable e) {
			VLog.d(TAG, "copyNativeBinaries with error : %s", e.getLocalizedMessage());
			e.printStackTrace();
		}

		return -1;
	}

	@TargetApi(Build.VERSION_CODES.LOLLIPOP)
	private static boolean isVM64(Set<String> supportedABIs) {
		if (Build.SUPPORTED_64_BIT_ABIS.length == 0) {
			return false;
		}

		if (supportedABIs == null || supportedABIs.isEmpty()) {
			return true;
		}

		for (String supportedAbi : supportedABIs) {
			if ("arm64-v8a".equals(supportedAbi) || "x86_64".equals(supportedAbi) || "mips64".equals(supportedAbi)) {
				return true;
			}
		}

		return false;
	}

	private static Set<String> getABIsFromApk(String apk) {
		// Handle split APK directories: path may be a directory containing base.apk + split APKs
		File apkPath = new File(apk);
		if (apkPath.isDirectory()) {
			Set<String> allABIs = new HashSet<>();
			File[] apkFiles = apkPath.listFiles((dir, name) -> name.endsWith(".apk"));
			if (apkFiles != null) {
				for (File f : apkFiles) {
					Set<String> abis = getABIsFromSingleApk(f.getAbsolutePath());
					if (abis != null) {
						allABIs.addAll(abis);
					}
				}
			}
			return allABIs.isEmpty() ? null : allABIs;
		}
		return getABIsFromSingleApk(apk);
	}

	private static Set<String> getABIsFromSingleApk(String apk) {
		try (ZipFile apkFile = new ZipFile(apk)) {
			return collectAbisFromZip(apkFile);
		} catch (Exception e) {
			e.printStackTrace();
		}

		return null;
	}

	public static boolean isApk64(String apk) {
		long start = SystemClock.elapsedRealtime();
		Set<String> abIsFromApk = getABIsFromApk(apk);
		System.out.println("pkg: " + apk + " abis: " + abIsFromApk + " cost: " + (SystemClock.elapsedRealtime() - start));
		return isVM64(abIsFromApk);
	}
}
