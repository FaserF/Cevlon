#!/bin/bash
# Copy install scripts from repo-template/linux-tvos if available
# Fallback to empty files if not found

SOURCE_DIR="/root/GitHub/smarthome-launcher/repo-template/linux-tvos"
DIST_DIR="/root/GitHub/smarthome-launcher/installer-site/dist"

# Create dist directory if it doesn't exist
mkdir -p "$DIST_DIR"

# Copy install-linux.sh
if [ -f "$SOURCE_DIR/install-linux.sh" ]; then
  cp "$SOURCE_DIR/install-linux.sh" "$DIST_DIR/"
else
  echo "#!/bin/bash\n# Placeholder for install-linux.sh\n" > "$DIST_DIR/install-linux.sh"
  chmod +x "$DIST_DIR/install-linux.sh"
fi

# Copy macos-opencore-dualboot.sh
if [ -f "$SOURCE_DIR/macos-opencore-dualboot.sh" ]; then
  cp "$SOURCE_DIR/macos-opencore-dualboot.sh" "$DIST_DIR/"
else
  echo "#!/bin/bash\n# Placeholder for macos-opencore-dualboot.sh\n" > "$DIST_DIR/macos-opencore-dualboot.sh"
  chmod +x "$DIST_DIR/macos-opencore-dualboot.sh"
fi