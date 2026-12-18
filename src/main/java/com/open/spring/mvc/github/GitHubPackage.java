package com.open.spring.mvc.github;

/**
 * Marks this package for CallExceptionHandler's basePackageClasses, so its controllers' CallExceptions (a person
 * who isn't on the team, calls turned off) answer as every calls route does. GitHubExceptionHandler answers
 * GitHubExceptions from any package.
 */
public interface GitHubPackage {
}
