package dev.dave.shakers.push;

import java.util.Map;

// One push to one phone, in Expo's shape. data.type tells the app which screen to open.
public record PushMessage(String to, String title, String body, Map<String, Object> data) {
}
