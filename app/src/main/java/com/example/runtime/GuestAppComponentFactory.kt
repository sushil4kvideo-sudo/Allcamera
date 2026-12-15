package com.example.runtime

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AppComponentFactory
import android.app.Application
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentProvider
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build

/** Honors the guest APK's android:appComponentFactory contract. */
object GuestAppComponentFactory {
    @SuppressLint("NewApi")
    fun load(classLoader: ClassLoader, appInfo: ApplicationInfo): AppComponentFactory? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        val factoryName = appInfo.appComponentFactory?.takeIf { it.isNotBlank() }
        // Use platform defaults when no custom factory is declared in the guest manifest.
        if (factoryName == null) return null
        val instance = classLoader.loadClass(factoryName)
            .getDeclaredConstructor()
            .apply { isAccessible = true }
            .newInstance()
        return instance as? AppComponentFactory
            ?: throw IllegalStateException("Guest android:appComponentFactory $factoryName is not an AppComponentFactory.")
    }

    @SuppressLint("NewApi")
    fun instantiateApplication(factory: AppComponentFactory?, classLoader: ClassLoader, className: String): Application {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && factory != null) {
            return factory.instantiateApplication(classLoader, className)
        }
        // The manifest default is a platform Application; create it directly rather than asking
        // a guest DexClassLoader to resolve a framework class (important on Robolectric/ART).
        if (className == Application::class.java.name) return Application()
        return classLoader.loadClass(className).getDeclaredConstructor().newInstance() as Application
    }

    @SuppressLint("NewApi")
    fun instantiateActivity(factory: AppComponentFactory?, classLoader: ClassLoader, className: String, intent: Intent): Activity =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && factory != null) {
            factory.instantiateActivity(classLoader, className, intent)
        } else {
            classLoader.loadClass(className).getDeclaredConstructor().newInstance() as Activity
        }

    @SuppressLint("NewApi")
    fun instantiateService(factory: AppComponentFactory?, classLoader: ClassLoader, className: String, intent: Intent): Service =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && factory != null) {
            factory.instantiateService(classLoader, className, intent)
        } else {
            classLoader.loadClass(className).getDeclaredConstructor().newInstance() as Service
        }

    @SuppressLint("NewApi")
    fun instantiateReceiver(factory: AppComponentFactory?, classLoader: ClassLoader, className: String, intent: Intent): BroadcastReceiver =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && factory != null) {
            factory.instantiateReceiver(classLoader, className, intent)
        } else {
            classLoader.loadClass(className).getDeclaredConstructor().newInstance() as BroadcastReceiver
        }

    @SuppressLint("NewApi")
    fun instantiateProvider(factory: AppComponentFactory?, classLoader: ClassLoader, className: String): ContentProvider =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && factory != null) {
            factory.instantiateProvider(classLoader, className)
        } else {
            classLoader.loadClass(className).getDeclaredConstructor().newInstance() as ContentProvider
        }
}
