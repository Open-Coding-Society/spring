package com.open.spring.mvc.groups;

/**
 * S3 refused a request for a group's messages: the bucket answered from another region (a 301),
 * the keys have no permission (a 403), or the bucket or key settings are wrong. Unlike
 * {@link MessagesStorageUnavailableException}, waiting won't fix it. The change is refused and
 * the API answers 500, with a message that says what to ask for but not what S3 said (that
 * holds the bucket, the region and S3's request ids). S3's own answer is in the server log.
 */
public class MessagesStorageMisconfiguredException extends RuntimeException {

    public MessagesStorageMisconfiguredException(Throwable cause) {
        super("The chat storage is not set up correctly on this server, so this change was not saved. "
                + "Tell an admin to check the S3 settings; the details are in the server log.", cause);
    }
}
