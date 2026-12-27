# FileBot Pro for Unraid

Template for the [Docker image](https://filebotpro.davamu.dev/getting-started/docker/) that watches a folder and moves
the renamed files into the library.

To add it by hand, run this in the terminal of Unraid:

```bash
wget -O /boot/config/plugins/dockerMan/templates-user/my-filebot-pro.xml https://raw.githubusercontent.com/davamudev/filebot-pro/master/packaging/unraid/templates/filebot-pro.xml
```

Then open **Docker › Add Container**, choose **filebot-pro** as **Template** and set the folders.

Questions and bugs: [issues](https://github.com/davamudev/filebot-pro/issues).
